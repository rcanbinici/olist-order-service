-- Every category from either file; name_en stays NULL where there is no translation.
INSERT INTO category (name, name_en)
SELECT name, t.product_category_name_english
FROM (
    SELECT product_category_name AS name FROM staging.products WHERE product_category_name <> ''
    UNION
    SELECT product_category_name FROM staging.category_translation
) names
LEFT JOIN staging.category_translation t ON t.product_category_name = names.name
ON CONFLICT DO NOTHING;
