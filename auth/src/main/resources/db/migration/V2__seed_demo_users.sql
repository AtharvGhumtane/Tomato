-- Demo users for local testing and evaluation (password for all: demo1234)
-- BCrypt hash generated with Spring Security BCryptPasswordEncoder for 'demo1234'
INSERT INTO identity (id, role, login, password_hash, enabled)
VALUES
    ('customer_demo', 'CUSTOMER', 'demo-customer', '$2a$10$ec8q63rZ2Eo5qGJA7rPhoupniO52584r03jI/TCCdAzVsIWxdbfVW', TRUE),
    ('restaurant_demo', 'RESTAURANT', 'demo-restaurant', '$2a$10$ec8q63rZ2Eo5qGJA7rPhoupniO52584r03jI/TCCdAzVsIWxdbfVW', TRUE),
    ('rider_demo', 'RIDER', 'demo-rider', '$2a$10$ec8q63rZ2Eo5qGJA7rPhoupniO52584r03jI/TCCdAzVsIWxdbfVW', TRUE),
    ('admin_demo', 'ADMIN', 'demo-admin', '$2a$10$ec8q63rZ2Eo5qGJA7rPhoupniO52584r03jI/TCCdAzVsIWxdbfVW', TRUE)
ON CONFLICT (id) DO NOTHING;
