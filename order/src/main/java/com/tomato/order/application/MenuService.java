package com.tomato.order.application;

import com.tomato.order.application.OrderService.ItemInput;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

/** Lets owners edit their menus, and checks orders against them. */
@Service
public class MenuService {

    public record DishInput(
            @NotBlank @Size(max = 60) String section,
            @NotBlank @Size(max = 120) String name,
            @NotNull @Size(max = 300) String description,
            @Min(1) @Max(10_000_000) long price,
            boolean vegetarian,
            @NotNull Boolean available) {}

    private record MenuPrice(long price, boolean available) {}

    private final JdbcTemplate jdbc;

    public MenuService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns the new dish's id, which is unique within its restaurant. */
    @Transactional
    public int add(String restaurantId, String ownerId, DishInput dish) {
        lockOwned(restaurantId, ownerId); // Two dishes added at once must not get the same id
        Integer id = jdbc.queryForObject(
                "SELECT coalesce(max(position), 0) + 1 FROM menu_item WHERE restaurant_id = ?", Integer.class, restaurantId);
        uniqueName(() -> jdbc.update("""
                INSERT INTO menu_item(restaurant_id, position, section, name, description, price, vegetarian, available)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, restaurantId, id, dish.section().strip(), dish.name().strip(), dish.description().strip(),
                dish.price(), dish.vegetarian(), dish.available()));
        jdbc.update("UPDATE restaurant SET menu_required = TRUE WHERE id = ?", restaurantId);
        return id;
    }

    @Transactional
    public void update(String restaurantId, int dishId, String ownerId, DishInput dish) {
        lockOwned(restaurantId, ownerId);
        requireFound(uniqueName(() -> jdbc.update("""
                UPDATE menu_item SET section = ?, name = ?, description = ?, price = ?, vegetarian = ?, available = ?
                WHERE restaurant_id = ? AND position = ?
                """, dish.section().strip(), dish.name().strip(), dish.description().strip(), dish.price(),
                dish.vegetarian(), dish.available(), restaurantId, dishId)));
    }

    /** Past orders keep their own copy of the dish's name and price. */
    @Transactional
    public void remove(String restaurantId, int dishId, String ownerId) {
        lockOwned(restaurantId, ownerId);
        requireFound(jdbc.update("DELETE FROM menu_item WHERE restaurant_id = ? AND position = ?", restaurantId, dishId));
    }

    /** Rejects dishes that are not on the menu, are sold out, or have a price the restaurant did not set. */
    public void checkItems(String restaurantId, List<ItemInput> items) {
        Map<String, MenuPrice> menu = new HashMap<>();
        jdbc.query("SELECT name, price, available FROM menu_item WHERE restaurant_id = ?", rs -> {
            menu.put(rs.getString("name"), new MenuPrice(rs.getLong("price"), rs.getBoolean("available")));
        }, restaurantId);
        for (ItemInput item : items) {
            MenuPrice current = menu.get(item.name());
            if (current == null) {
                throw changed(item.name() + " is not on the menu");
            }
            if (!current.available()) {
                throw changed(item.name() + " is sold out");
            }
            if (current.price() != item.unit_price()) {
                throw changed("The price of " + item.name() + " is now " + current.price());
            }
        }
    }

    private void lockOwned(String restaurantId, String ownerId) {
        List<String> owner = jdbc.queryForList(
                "SELECT owner_identity_id FROM restaurant WHERE id = ? FOR UPDATE", String.class, restaurantId);
        if (owner.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant not found");
        }
        if (!owner.get(0).equals(ownerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This is not your restaurant");
        }
    }

    private static int uniqueName(IntSupplier write) {
        try {
            return write.getAsInt();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Your menu already has a dish with this name");
        }
    }

    private static void requireFound(int changedRows) {
        if (changedRows == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dish not found");
        }
    }

    private static ResponseStatusException changed(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
