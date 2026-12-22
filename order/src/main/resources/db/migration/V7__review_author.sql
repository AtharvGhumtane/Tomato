-- The customer's name when they wrote the review. Older reviews have none.
ALTER TABLE review ADD COLUMN author_name TEXT;
