package com.tomato.order.application;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** Read-only lists for the web app. */
@Service
public class OrderQueryService {

    private static final int MAX_ORDERS = 100;

    public record Point(double lat, double lng) {}
    public record MenuItem(String section, String name, String description, long price, boolean vegetarian) {}
    public record RestaurantView(String id, String name, Point location, List<MenuItem> menu) {}
    public record RestaurantRef(String id, String name) {}
    public record Item(String name, int quantity, long unit_price) {}
    public record Step(String status, String at) {}
    public record OrderView(String id, String status, String payment_state, long total, RestaurantRef restaurant,
                            String assigned_rider_id, Point pickup, Point dropoff, String created_at,
                            List<Item> items, List<Step> timeline) {}

    private final NamedParameterJdbcTemplate jdbc;

    public OrderQueryService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<RestaurantView> listRestaurants() {
        Map<String, RestaurantView> restaurants = new LinkedHashMap<>();
        jdbc.query("""
                SELECT r.id, r.name AS restaurant, r.pickup_lat, r.pickup_lng,
                       m.section, m.name, m.description, m.price, m.vegetarian
                FROM restaurant r JOIN menu_item m ON m.restaurant_id = r.id
                WHERE r.active
                ORDER BY r.name, m.position
                """, rs -> {
            String id = rs.getString("id");
            RestaurantView view = restaurants.get(id);
            if (view == null) {
                view = new RestaurantView(id, rs.getString("restaurant"),
                        new Point(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")), new ArrayList<>());
                restaurants.put(id, view);
            }
            view.menu().add(new MenuItem(rs.getString("section"), rs.getString("name"), rs.getString("description"),
                    rs.getLong("price"), rs.getBoolean("vegetarian")));
        });
        return List.copyOf(restaurants.values());
    }

    /** Orders the caller may see. Unfinished ones come first, except for admins, who get the newest of all orders. */
    public List<OrderView> listOrders(String actorId, String role) {
        String scope = switch (role) {
            case "CUSTOMER" -> "o.customer_id = :actor";
            case "RESTAURANT" -> "o.restaurant_id IN (SELECT id FROM restaurant WHERE owner_identity_id = :actor)";
            case "RIDER" -> "o.assigned_rider_id = :actor";
            case "ADMIN" -> "TRUE";
            default -> throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unknown role");
        };
        String unfinishedFirst = "ADMIN".equals(role) ? "" : "(o.status IN ('DELIVERED', 'CANCELLED')), ";

        Map<String, OrderView> orders = new LinkedHashMap<>();
        jdbc.query("""
                SELECT o.*, r.name AS restaurant
                FROM orders o JOIN restaurant r ON r.id = o.restaurant_id
                WHERE %s
                ORDER BY %s o.created_at DESC
                LIMIT :limit
                """.formatted(scope, unfinishedFirst), Map.of("actor", actorId, "limit", MAX_ORDERS), rs -> {
            orders.put(rs.getString("id"), new OrderView(
                    rs.getString("id"), rs.getString("status"), rs.getString("payment_state"), rs.getLong("total"),
                    new RestaurantRef(rs.getString("restaurant_id"), rs.getString("restaurant")),
                    rs.getString("assigned_rider_id"),
                    new Point(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")),
                    new Point(rs.getDouble("dropoff_lat"), rs.getDouble("dropoff_lng")),
                    rs.getTimestamp("created_at").toInstant().toString(),
                    new ArrayList<>(), new ArrayList<>()));
        });
        if (orders.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource ids = new MapSqlParameterSource("ids", orders.keySet());
        jdbc.query("SELECT order_id, name, quantity, unit_price FROM order_item WHERE order_id IN (:ids) ORDER BY id", ids, rs -> {
            orders.get(rs.getString("order_id")).items()
                    .add(new Item(rs.getString("name"), rs.getInt("quantity"), rs.getLong("unit_price")));
        });
        // Payment audits keep the same status; only real status changes belong in the timeline
        jdbc.query("""
                SELECT order_id, to_status, created_at FROM order_audit
                WHERE order_id IN (:ids) AND (from_status IS NULL OR from_status <> to_status)
                ORDER BY created_at
                """, ids, rs -> {
            orders.get(rs.getString("order_id")).timeline()
                    .add(new Step(rs.getString("to_status"), rs.getTimestamp("created_at").toInstant().toString()));
        });
        return List.copyOf(orders.values());
    }
}
