CREATE TABLE restaurant (
    id TEXT PRIMARY KEY,
    owner_identity_id TEXT NOT NULL,
    name TEXT NOT NULL,
    pickup_lat DOUBLE PRECISION NOT NULL CHECK (pickup_lat BETWEEN -90 AND 90),
    pickup_lng DOUBLE PRECISION NOT NULL CHECK (pickup_lng BETWEEN -180 AND 180),
    active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE INDEX idx_restaurant_owner ON restaurant (owner_identity_id);
