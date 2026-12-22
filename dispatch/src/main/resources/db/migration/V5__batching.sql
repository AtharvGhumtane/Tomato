-- Drop-off is needed to decide whether two orders fit one trip; older jobs keep NULL and are never batched.
ALTER TABLE dispatch_job ADD COLUMN dropoff_lat DOUBLE PRECISION;
ALTER TABLE dispatch_job ADD COLUMN dropoff_lng DOUBLE PRECISION;
ALTER TABLE assignment ADD COLUMN picked_up_at TIMESTAMPTZ;
ALTER TABLE offer ADD COLUMN batched_with_order_id TEXT;
