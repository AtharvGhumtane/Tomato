-- Any event may arrive before order.created, so these stay unknown until a later event supplies them.
ALTER TABLE tracking_order ALTER COLUMN customer_id DROP NOT NULL;
ALTER TABLE tracking_order ALTER COLUMN dropoff_lat DROP NOT NULL;
ALTER TABLE tracking_order ALTER COLUMN dropoff_lng DROP NOT NULL;
