-- Kitchens that sell from a menu: the server checks dishes and prices. Evaluation kitchens have no menu.
ALTER TABLE restaurant ADD COLUMN menu_required BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE restaurant SET menu_required = TRUE WHERE id IN (SELECT restaurant_id FROM menu_item);

ALTER TABLE menu_item ADD COLUMN available BOOLEAN NOT NULL DEFAULT TRUE;
-- Orders name their dishes, so a name must mean one dish
CREATE UNIQUE INDEX idx_menu_item_name ON menu_item (restaurant_id, lower(name));

-- One review per delivered order
CREATE TABLE review (
    id TEXT PRIMARY KEY,
    order_id TEXT NOT NULL UNIQUE REFERENCES orders(id),
    restaurant_id TEXT NOT NULL REFERENCES restaurant(id),
    customer_id TEXT NOT NULL,
    stars INT NOT NULL CHECK (stars BETWEEN 1 AND 5),
    comment TEXT,
    hidden BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_review_restaurant ON review (restaurant_id, created_at DESC);
