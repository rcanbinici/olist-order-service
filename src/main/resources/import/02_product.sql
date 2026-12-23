INSERT INTO product (id, category_name, name_length, description_length, photos_qty,
                     weight_g, length_cm, height_cm, width_cm)
SELECT product_id,
       NULLIF(product_category_name, ''),
       NULLIF(product_name_lenght, '')::integer,
       NULLIF(product_description_lenght, '')::integer,
       NULLIF(product_photos_qty, '')::integer,
       NULLIF(product_weight_g, '')::integer,
       NULLIF(product_length_cm, '')::integer,
       NULLIF(product_height_cm, '')::integer,
       NULLIF(product_width_cm, '')::integer
FROM staging.products
ON CONFLICT DO NOTHING;
