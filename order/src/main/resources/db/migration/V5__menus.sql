-- Menus for the web app. Restaurants without a menu (such as evaluation ones) are not listed there.
CREATE TABLE menu_item (
    restaurant_id TEXT NOT NULL REFERENCES restaurant(id),
    position INT NOT NULL,
    section TEXT NOT NULL,
    name TEXT NOT NULL,
    description TEXT NOT NULL,
    price BIGINT NOT NULL CHECK (price > 0),
    vegetarian BOOLEAN NOT NULL,
    PRIMARY KEY (restaurant_id, position)
);

-- Newest orders for the admin list
CREATE INDEX idx_orders_created ON orders (created_at DESC);

-- All demo kitchens belong to the demo-restaurant login
UPDATE restaurant SET name = 'Kurla Tiffin Room' WHERE id = 'restaurant_demo';
INSERT INTO restaurant (id, owner_identity_id, name, pickup_lat, pickup_lng, active) VALUES
    ('restaurant_dosa', 'restaurant_demo', 'Matunga Dosa Press', 19.07, 72.869, TRUE),
    ('restaurant_biryani', 'restaurant_demo', 'Mill Road Biryani', 19.0815, 72.885, TRUE),
    ('restaurant_chaat', 'restaurant_demo', 'Sion Chaat Counter', 19.069, 72.881, TRUE)
ON CONFLICT (id) DO NOTHING;

INSERT INTO menu_item (restaurant_id, position, section, name, description, price, vegetarian) VALUES
    ('restaurant_demo', 1, 'Tiffins', 'Everyday tiffin', 'Two sabzis, dal, rice, three rotis', 180, TRUE),
    ('restaurant_demo', 2, 'Tiffins', 'Sunday tiffin', 'Chicken curry, jeera rice, two rotis, kheer', 260, FALSE),
    ('restaurant_demo', 3, 'Tiffins', 'Light tiffin', 'Moong dal khichdi, kadhi, papad', 150, TRUE),
    ('restaurant_demo', 4, 'Sides', 'Kanda bhaji', 'Onion fritters, green chutney', 90, TRUE),
    ('restaurant_demo', 5, 'Sides', 'Solkadhi', 'Kokum and coconut milk, served cold', 70, TRUE),
    ('restaurant_demo', 6, 'Sides', 'Extra rotis', 'Set of three', 36, TRUE),
    ('restaurant_dosa', 1, 'Dosa', 'Ghee podi dosa', 'Gunpowder, ghee, coconut chutney', 140, TRUE),
    ('restaurant_dosa', 2, 'Dosa', 'Mysore masala dosa', 'Red chutney, potato, extra crisp', 160, TRUE),
    ('restaurant_dosa', 3, 'Dosa', 'Egg dosa', 'Two eggs, onion, pepper', 150, FALSE),
    ('restaurant_dosa', 4, 'Steamed', 'Idli, plate of three', 'Sambar and two chutneys', 80, TRUE),
    ('restaurant_dosa', 5, 'Steamed', 'Medu vada', 'Two pieces, sambar', 95, TRUE),
    ('restaurant_dosa', 6, 'Coffee', 'Filter coffee', 'Strong, in a flask for two', 60, TRUE),
    ('restaurant_biryani', 1, 'Biryani', 'Chicken dum biryani', 'Half handi, raita, salan', 290, FALSE),
    ('restaurant_biryani', 2, 'Biryani', 'Mutton dum biryani', 'Half handi, raita, salan', 380, FALSE),
    ('restaurant_biryani', 3, 'Biryani', 'Kathal biryani', 'Jackfruit, fried onion, raita', 240, TRUE),
    ('restaurant_biryani', 4, 'Kebabs', 'Seekh kebab', 'Four pieces, mint chutney', 220, FALSE),
    ('restaurant_biryani', 5, 'Kebabs', 'Paneer tikka', 'Six pieces', 210, TRUE),
    ('restaurant_biryani', 6, 'Sweet', 'Phirni', 'Set in clay, pistachio', 80, TRUE),
    ('restaurant_chaat', 1, 'Chaat', 'Sev puri', 'Six pieces, raw mango', 80, TRUE),
    ('restaurant_chaat', 2, 'Chaat', 'Ragda pattice', 'White peas, two potato patties', 110, TRUE),
    ('restaurant_chaat', 3, 'Chaat', 'Dahi batata puri', 'Six pieces, sweet curd', 100, TRUE),
    ('restaurant_chaat', 4, 'Pav', 'Vada pav, two', 'Garlic chutney, fried chilli', 60, TRUE),
    ('restaurant_chaat', 5, 'Pav', 'Pav bhaji', 'Four pavs, butter', 150, TRUE),
    ('restaurant_chaat', 6, 'Drinks', 'Kala khatta soda', 'Jamun, black salt', 50, TRUE);
