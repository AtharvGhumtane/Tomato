package com.tomato.order.application;

import com.tomato.order.domain.Order;
import com.tomato.order.domain.OrderStatus;
import com.tomato.order.persistence.OrderRepository;
import com.tomato.order.persistence.RestaurantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class ReviewService {

    private static final int MAX_LISTED = 50;

    /** {@code author} is null for reviews written before names were kept. */
    public record ReviewView(String id, String author, int stars, String comment, boolean hidden, String created_at) {}

    private final OrderRepository orders;
    private final RestaurantRepository restaurants;
    private final ProfileClient profiles;
    private final JdbcTemplate jdbc;

    public ReviewService(OrderRepository orders, RestaurantRepository restaurants, ProfileClient profiles, JdbcTemplate jdbc) {
        this.orders = orders;
        this.restaurants = restaurants;
        this.profiles = profiles;
        this.jdbc = jdbc;
    }

    public void create(String orderId, String actorId, String role, String authorization, int stars, String comment) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        if (!"CUSTOMER".equals(role) || !order.getCustomerId().equals(actorId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the customer of this order can review it");
        }
        if (order.getStatus() != OrderStatus.DELIVERED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You can review an order after it is delivered");
        }
        int created = jdbc.update("""
                INSERT INTO review(id, order_id, restaurant_id, customer_id, author_name, stars, comment)
                VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (order_id) DO NOTHING
                """, "review_" + UUID.randomUUID(), orderId, order.getRestaurantId(), actorId,
                profiles.nameOf(authorization), stars, comment == null || comment.isBlank() ? null : comment.strip());
        if (created == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You already reviewed this order");
        }
    }

    /** Newest first. Only admins also see hidden reviews. */
    public List<ReviewView> list(String restaurantId, String role) {
        if (!restaurants.existsById(restaurantId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant not found");
        }
        return jdbc.query("""
                SELECT id, author_name, stars, comment, hidden, created_at FROM review
                WHERE restaurant_id = ? AND (NOT hidden OR ?)
                ORDER BY created_at DESC LIMIT ?
                """, (rs, n) -> new ReviewView(rs.getString("id"), rs.getString("author_name"),
                rs.getInt("stars"), rs.getString("comment"), rs.getBoolean("hidden"), rs.getTimestamp("created_at").toInstant().toString()),
                restaurantId, "ADMIN".equals(role), MAX_LISTED);
    }

    /** Hidden reviews do not count towards the rating. */
    public void setHidden(String reviewId, boolean hidden, String role) {
        if (!"ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only admins can hide reviews");
        }
        if (jdbc.update("UPDATE review SET hidden = ? WHERE id = ?", hidden, reviewId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found");
        }
    }
}
