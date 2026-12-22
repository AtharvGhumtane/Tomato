-- Needed to estimate rider -> restaurant -> customer before pickup. Filled by events or the Order context.
ALTER TABLE tracking_order ADD COLUMN pickup_lat DOUBLE PRECISION;
ALTER TABLE tracking_order ADD COLUMN pickup_lng DOUBLE PRECISION;
