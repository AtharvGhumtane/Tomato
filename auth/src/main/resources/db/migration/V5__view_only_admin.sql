-- A view-only admin sees the admin pages; the gateway refuses every change it tries to make
ALTER TABLE identity ADD COLUMN read_only BOOLEAN NOT NULL DEFAULT FALSE;
