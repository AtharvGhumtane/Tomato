-- Ensure admin_demo does NOT use the shared demo1234 password.
-- Password is set from the ADMIN_PASSWORD environment variable on Auth startup.
UPDATE identity
SET password_hash = NULL,
    enabled = FALSE
WHERE id = 'admin_demo' AND role = 'ADMIN';
