-- Demo rider for local testing and evaluation
INSERT INTO rider (id, capacity, used_slots, enabled)
VALUES ('rider_demo', 2, 0, TRUE)
ON CONFLICT (id) DO NOTHING;
