-- One person has one account. Each role they use is a separate identity with its own id and history.
CREATE TABLE account (
    id TEXT PRIMARY KEY,
    email TEXT NOT NULL UNIQUE CHECK (email = lower(email)),
    name TEXT NOT NULL,
    password_hash TEXT,
    google_subject TEXT UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (password_hash IS NOT NULL OR google_subject IS NOT NULL)
);

-- Demo, evaluation and admin identities have no account
ALTER TABLE identity
    ADD COLUMN account_id TEXT REFERENCES account(id),
    ADD COLUMN last_used_at TIMESTAMPTZ,
    ADD CONSTRAINT identity_admin_has_no_account CHECK (account_id IS NULL OR role <> 'ADMIN'),
    ADD CONSTRAINT identity_one_per_role UNIQUE (account_id, role);

-- Restaurants and riders can only work after an admin approves them
CREATE TABLE partner_application (
    identity_id TEXT PRIMARY KEY REFERENCES identity(id),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    vehicle TEXT CHECK (vehicle IN ('BICYCLE', 'SCOOTER', 'MOTORCYCLE')),
    restaurant_name TEXT,
    lat DOUBLE PRECISION CHECK (lat BETWEEN -90 AND 90),
    lng DOUBLE PRECISION CHECK (lng BETWEEN -180 AND 180),
    reason TEXT,
    applied_at TIMESTAMPTZ NOT NULL,
    decided_at TIMESTAMPTZ,
    decided_by TEXT,
    CHECK (vehicle IS NOT NULL OR (restaurant_name IS NOT NULL AND lat IS NOT NULL AND lng IS NOT NULL))
);

CREATE INDEX idx_partner_application_status ON partner_application (status, applied_at);

-- A finished Google login waiting for the app to collect it. The code itself is only in the browser's cookie.
CREATE TABLE google_login (
    code_hash TEXT PRIMARY KEY,
    subject TEXT NOT NULL,
    email TEXT NOT NULL,
    name TEXT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);
