-- Demo restaurant for local testing and evaluation (owned by demo-restaurant identity)
INSERT INTO restaurant (id, owner_identity_id, name, pickup_lat, pickup_lng, active)
VALUES ('restaurant_demo', 'restaurant_demo', 'Demo Restaurant', 19.0760, 72.8777, TRUE)
ON CONFLICT (id) DO NOTHING;
