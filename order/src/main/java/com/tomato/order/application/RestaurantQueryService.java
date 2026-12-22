package com.tomato.order.application;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** Finds restaurants for customers and for their owners. */
@Service
public class RestaurantQueryService {

    public enum Sort { NAME, RATING, DISTANCE }

    public record Search(String text, boolean vegetarian, Sort sort, Double lat, Double lng) {}

    public record Point(double lat, double lng) {}

    public record Dish(int id, String section, String name, String description, long price,
                       boolean vegetarian, boolean available) {}

    public record RestaurantView(String id, String name, Point location, Double rating, int rating_count,
                                 Double distance_km, List<Dish> menu) {}

    private static final double EARTH_RADIUS_KM = 6371.0;

    private static final String SELECT = """
            SELECT r.id AS restaurant_id, r.name AS restaurant, r.pickup_lat, r.pickup_lng, v.rating, v.rating_count,
                   m.position, m.section, m.name, m.description, m.price, m.vegetarian, m.available
            FROM restaurant r
            LEFT JOIN menu_item m ON m.restaurant_id = r.id
            LEFT JOIN (SELECT restaurant_id, round(avg(stars), 1) AS rating, count(*) AS rating_count
                       FROM review WHERE NOT hidden GROUP BY restaurant_id) v ON v.restaurant_id = r.id
            WHERE %s
            ORDER BY r.name, r.id, m.position
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public RestaurantQueryService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Open restaurants with a menu. If only some dishes match the search, only those are returned. */
    public List<RestaurantView> search(Search search) {
        boolean located = search.lat() != null && search.lng() != null;
        if (search.sort() == Sort.DISTANCE && !located) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sorting by distance needs lat and lng");
        }
        String text = search.text() == null ? "" : search.text().strip();
        var params = new MapSqlParameterSource("text", "%" + text.replaceAll("([\\\\%_])", "\\\\$1") + "%")
                .addValue("vegetarian", search.vegetarian());
        List<RestaurantView> found = query("""
                r.active AND m.position IS NOT NULL AND (NOT :vegetarian OR m.vegetarian)
                AND (r.name ILIKE :text OR m.name ILIKE :text OR m.section ILIKE :text)
                """, params, located ? new Point(search.lat(), search.lng()) : null);
        return switch (search.sort()) {
            case NAME -> found;
            case RATING -> sorted(found, Comparator.comparing(RestaurantView::rating,
                    Comparator.nullsLast(Comparator.reverseOrder())));
            case DISTANCE -> sorted(found, Comparator.comparing(RestaurantView::distance_km));
        };
    }

    /** Everything the owner can edit, including restaurants that have no dishes yet. */
    public List<RestaurantView> ownedBy(String ownerId) {
        return query("r.owner_identity_id = :owner", new MapSqlParameterSource("owner", ownerId), null);
    }

    private List<RestaurantView> query(String condition, MapSqlParameterSource params, Point from) {
        Map<String, RestaurantView> restaurants = new LinkedHashMap<>();
        jdbc.query(SELECT.formatted(condition), params, rs -> {
            String id = rs.getString("restaurant_id");
            RestaurantView view = restaurants.get(id);
            if (view == null) {
                Point location = new Point(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng"));
                var rating = rs.getBigDecimal("rating");
                view = new RestaurantView(id, rs.getString("restaurant"), location,
                        rating == null ? null : rating.doubleValue(), rs.getInt("rating_count"),
                        from == null ? null : distanceKm(from, location), new ArrayList<>());
                restaurants.put(id, view);
            }
            if (rs.getString("name") != null) {
                view.menu().add(new Dish(rs.getInt("position"), rs.getString("section"), rs.getString("name"),
                        rs.getString("description"), rs.getLong("price"), rs.getBoolean("vegetarian"),
                        rs.getBoolean("available")));
            }
        });
        return List.copyOf(restaurants.values());
    }

    private static List<RestaurantView> sorted(List<RestaurantView> restaurants, Comparator<RestaurantView> order) {
        return restaurants.stream().sorted(order).toList();
    }

    /** Straight-line distance, rounded to 100 metres. */
    private static double distanceKm(Point a, Point b) {
        double dLat = Math.toRadians(b.lat() - a.lat());
        double dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat())) * Math.pow(Math.sin(dLng / 2), 2);
        return Math.round(2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(h))) * 10) / 10.0;
    }
}
