-- Raw copies of the Olist CSV files. Columns are text and named after the CSV headers, including the
-- misspelled "lenght". UNLOGGED is safe because every import run empties and refills these tables.
CREATE SCHEMA staging;

CREATE UNLOGGED TABLE staging.orders (
    line_number                   integer NOT NULL,
    order_id                      text,
    customer_id                   text,
    order_status                  text,
    order_purchase_timestamp      text,
    order_approved_at             text,
    order_delivered_carrier_date  text,
    order_delivered_customer_date text,
    order_estimated_delivery_date text
);

CREATE UNLOGGED TABLE staging.customers (
    line_number              integer NOT NULL,
    customer_id              text,
    customer_unique_id       text,
    customer_zip_code_prefix text,
    customer_city            text,
    customer_state           text
);

CREATE UNLOGGED TABLE staging.order_items (
    line_number         integer NOT NULL,
    order_id            text,
    order_item_id       text,
    product_id          text,
    seller_id           text,
    shipping_limit_date text,
    price               text,
    freight_value       text
);

CREATE UNLOGGED TABLE staging.payments (
    line_number          integer NOT NULL,
    order_id             text,
    payment_sequential   text,
    payment_type         text,
    payment_installments text,
    payment_value        text
);

CREATE UNLOGGED TABLE staging.products (
    line_number                integer NOT NULL,
    product_id                 text,
    product_category_name      text,
    product_name_lenght        text,
    product_description_lenght text,
    product_photos_qty         text,
    product_weight_g           text,
    product_length_cm          text,
    product_height_cm          text,
    product_width_cm           text
);

CREATE UNLOGGED TABLE staging.sellers (
    line_number            integer NOT NULL,
    seller_id              text,
    seller_zip_code_prefix text,
    seller_city            text,
    seller_state           text
);

CREATE UNLOGGED TABLE staging.category_translation (
    line_number                   integer NOT NULL,
    product_category_name         text,
    product_category_name_english text
);
