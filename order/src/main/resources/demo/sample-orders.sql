-- Made-up orders and reviews for DEMO_DATA_ENABLED. Running this again changes nothing.
INSERT INTO orders(id, customer_id, restaurant_id, status, total, dropoff_lat, dropoff_lng, pickup_lat, pickup_lng,
                   payment_state, assigned_rider_id, created_at, updated_at)
SELECT s.id, s.customer, r.id, s.status, s.total, s.lat, s.lng, r.pickup_lat, r.pickup_lng, 'PAID', s.rider,
       now() - s.age, now() - s.age + interval '31 minutes'
FROM (VALUES
    ('order_sample_a41c', 'customer_demo',     'restaurant_demo',    'DELIVERED', 450, 19.0812, 72.8821, 'rider_demo', interval '26 hours'),
    ('order_sample_b72e', 'customer_sample_1', 'restaurant_dosa',    'DELIVERED', 220, 19.0745, 72.8648, 'rider_demo', interval '29 hours'),
    ('order_sample_c93a', 'customer_sample_2', 'restaurant_biryani', 'DELIVERED', 660, 19.0861, 72.8903, 'rider_demo', interval '47 hours'),
    ('order_sample_d15f', 'customer_sample_3', 'restaurant_chaat',   'DELIVERED', 210, 19.0634, 72.8772, 'rider_demo', interval '51 hours'),
    ('order_sample_e68b', 'customer_sample_1', 'restaurant_demo',    'DELIVERED', 220, 19.0745, 72.8648, 'rider_demo', interval '73 hours'),
    ('order_sample_f20d', 'customer_demo',     'restaurant_biryani', 'CANCELLED', 210, 19.0812, 72.8821, NULL,         interval '50 hours')
) AS s(id, customer, restaurant, status, total, lat, lng, rider, age)
JOIN restaurant r ON r.id = s.restaurant
ON CONFLICT DO NOTHING;

INSERT INTO order_item(id, order_id, name, quantity, unit_price, line_total) VALUES
    ('item_sample_01', 'order_sample_a41c', 'Everyday tiffin', 2, 180, 360),
    ('item_sample_02', 'order_sample_a41c', 'Kanda bhaji', 1, 90, 90),
    ('item_sample_03', 'order_sample_b72e', 'Mysore masala dosa', 1, 160, 160),
    ('item_sample_04', 'order_sample_b72e', 'Filter coffee', 1, 60, 60),
    ('item_sample_05', 'order_sample_c93a', 'Chicken dum biryani', 2, 290, 580),
    ('item_sample_06', 'order_sample_c93a', 'Phirni', 1, 80, 80),
    ('item_sample_07', 'order_sample_d15f', 'Sev puri', 2, 80, 160),
    ('item_sample_08', 'order_sample_d15f', 'Kala khatta soda', 1, 50, 50),
    ('item_sample_09', 'order_sample_e68b', 'Light tiffin', 1, 150, 150),
    ('item_sample_10', 'order_sample_e68b', 'Solkadhi', 1, 70, 70),
    ('item_sample_11', 'order_sample_f20d', 'Paneer tikka', 1, 210, 210)
ON CONFLICT DO NOTHING;

INSERT INTO order_audit(id, order_id, actor_id, from_status, to_status, created_at)
SELECT 'audit_' || o.id || '_' || s.to_status, o.id, 'sample', s.from_status, s.to_status, o.created_at + s.after
FROM orders o
JOIN (VALUES
    ('DELIVERED', NULL,        'PLACED',    interval '0'),
    ('DELIVERED', 'PLACED',    'ACCEPTED',  interval '2 minutes'),
    ('DELIVERED', 'ACCEPTED',  'READY',     interval '14 minutes'),
    ('DELIVERED', 'READY',     'PICKED_UP', interval '19 minutes'),
    ('DELIVERED', 'PICKED_UP', 'DELIVERED', interval '31 minutes'),
    ('CANCELLED', NULL,        'PLACED',    interval '0'),
    ('CANCELLED', 'PLACED',    'CANCELLED', interval '4 minutes')
) AS s(final_status, from_status, to_status, after) ON s.final_status = o.status
WHERE o.id LIKE 'order\_sample\_%'
ON CONFLICT DO NOTHING;

INSERT INTO review(id, order_id, restaurant_id, customer_id, author_name, stars, comment, created_at)
SELECT 'review_' || o.id, o.id, o.restaurant_id, o.customer_id, s.author, s.stars, s.words, o.created_at + interval '1 hour'
FROM (VALUES
    ('order_sample_b72e', 'Asha Rao',    5, 'Crisp dosa, and the coffee was still hot.'),
    ('order_sample_c93a', 'Rohan Iyer',  4, 'Generous portion. A little more raita next time.'),
    ('order_sample_d15f', 'Sana Shaikh', 5, 'Fresh and spicy, and nothing had gone soggy.'),
    ('order_sample_e68b', 'Asha Rao',    4, 'Simple home food. Came on time.')
) AS s(order_id, author, stars, words)
JOIN orders o ON o.id = s.order_id
ON CONFLICT DO NOTHING;
