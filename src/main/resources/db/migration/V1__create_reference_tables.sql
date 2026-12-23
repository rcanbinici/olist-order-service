CREATE TABLE category (
    name    varchar(100) NOT NULL,
    name_en varchar(100),
    CONSTRAINT pk_category PRIMARY KEY (name)
);

-- The measures are nullable because the source data has gaps.
CREATE TABLE product (
    id                 varchar(32) NOT NULL,
    category_name      varchar(100),
    name_length        integer,
    description_length integer,
    photos_qty         integer,
    weight_g           integer,
    length_cm          integer,
    height_cm          integer,
    width_cm           integer,
    CONSTRAINT pk_product PRIMARY KEY (id),
    CONSTRAINT fk_product_category FOREIGN KEY (category_name) REFERENCES category (name)
);

CREATE INDEX ix_product_category_name ON product (category_name);

-- Zip code prefixes are text everywhere because they can start with zero.
CREATE TABLE seller (
    id              varchar(32)  NOT NULL,
    zip_code_prefix varchar(5)   NOT NULL,
    city            varchar(100) NOT NULL,
    state           varchar(2)   NOT NULL,
    CONSTRAINT pk_seller PRIMARY KEY (id)
);

-- One row per real person (Olist's customer_unique_id), with the last known address.
CREATE TABLE customer (
    id              varchar(32) NOT NULL,
    zip_code_prefix varchar(5),
    city            varchar(100),
    state           varchar(2),
    CONSTRAINT pk_customer PRIMARY KEY (id)
);
