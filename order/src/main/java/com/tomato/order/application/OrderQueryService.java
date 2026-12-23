package com.tomato.order.application;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** Order lists for the web app. */
@Service
public class OrderQueryService {

    private static final int MAX_ORDERS = 100;

    public record Point(double lat, double lng) {}
    public record RestaurantRef(String id, String name) {}
    public record Item(String name, int quantity, long unit_price) {}
    public record Step(String status, String at) {}
    public record OrderView(String id, String status, String payment_state, long total, RestaurantRef restaurant,
                            String assigned_rider_id, Point pickup, Point dropoff, String created_at,
                            List<Item> items, List<Step> timeline, Integer review_stars) {

        /** For view-only admins, whose password is public: shows the area, about 1 km wide, instead of the door. */
        public OrderView withRoughAddress() {
            Point area = new Point(Math.round(dropoff.lat() * 100) / 100.0, Math.round(dropoff.lng() * 100) / 100.0);
            return new OrderView(id, status, payment_state, total, restaurant, assigned_rider_id, pickup, area,
                    created_at, items, timeline, review_stars);
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    public OrderQueryService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
                SELECT o.*, r.name AS restaurant, v.stars
                FROM orders o JOIN restaurant r ON r.id = o.restaurant_id
                LEFT JOIN review v ON v.order_id = o.id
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
                    new ArrayList<>(), new ArrayList<>(), rs.getObject("stars", Integer.class)));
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
