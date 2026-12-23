INSERT INTO seller (id, zip_code_prefix, city, state)
SELECT seller_id, seller_zip_code_prefix, seller_city, seller_state
FROM staging.sellers
ON CONFLICT DO NOTHING;
