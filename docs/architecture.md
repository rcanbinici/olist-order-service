# Architecture

## Database schema

```mermaid
erDiagram
    category |o--o{ product : classifies
    customer ||--o{ orders : places
    orders ||--o{ order_line : contains
    orders ||--o{ payment : "is paid by"
    product ||--o{ order_line : "is sold in"
    seller ||--o{ order_line : fulfils

    category {
        varchar(100) name PK "Portuguese name"
        varchar(100) name_en "nullable"
    }
    product {
        varchar(32) id PK
        varchar(100) category_name FK "nullable"
        integer name_length "nullable"
        integer description_length "nullable"
        integer photos_qty "nullable"
        integer weight_g "nullable"
        integer length_cm "nullable"
        integer height_cm "nullable"
        integer width_cm "nullable"
    }
    seller {
        varchar(32) id PK
        varchar(5) zip_code_prefix
        varchar(100) city
        varchar(2) state
    }
    customer {
        varchar(32) id PK "Olist customer_unique_id"
        varchar(5) zip_code_prefix "nullable, last known"
        varchar(100) city "nullable, last known"
        varchar(2) state "nullable, last known"
    }
    orders {
        varchar(32) id PK
        varchar(32) customer_id FK
        varchar(32) source_customer_id UK "nullable, Olist customer_id"
        varchar(20) status
        timestamptz purchased_at
        timestamptz approved_at "nullable"
        timestamptz delivered_to_carrier_at "nullable"
        timestamptz delivered_to_customer_at "nullable"
        timestamptz estimated_delivery_at "nullable"
        varchar(5) delivery_zip_code_prefix
        varchar(100) delivery_city
        varchar(2) delivery_state
        bigint version "optimistic lock"
    }
    order_line {
        varchar(32) order_id PK, FK
        integer line_number PK
        varchar(32) product_id FK
        varchar(32) seller_id FK
        timestamptz shipping_limit_at "nullable"
        numeric price "12,2"
        numeric freight_value "12,2"
    }
    payment {
        varchar(32) order_id PK, FK
        integer sequence PK
        varchar(20) type
        integer installments
        numeric amount "12,2"
    }
```

## The Order aggregate

`Order` is the root of an aggregate that also contains its `OrderLine` and `Payment` entities. Lines and
payments have no repository and no meaning outside their order: they are identified by the order id plus a
number, are created only through methods on `Order`, and are saved and deleted together with it. Customer,
product and seller live independently, so the aggregate only refers to them through lazy associations. The
delivery address is copied onto the order, so it does not change when the customer moves. A version column
on `orders` detects two transactions changing the same order row; adding or removing only a line or a
payment does not increase that version.

## Bulk import

The `import` profile runs one Spring Batch job, `olistImportJob`, and then exits.

```mermaid
flowchart LR
    csv["7 Olist CSV files"] --> validate{"Row valid?"}
    subgraph job ["olistImportJob"]
        truncate["Truncate staging"] --> validate
        validate -- yes --> staging[("staging schema<br/>text columns")]
        staging --> transform["Transform<br/>INSERT ... SELECT<br/>one transaction"]
        transform --> domain[("Domain tables")]
        domain --> report["Report"]
    end
    validate -- no --> rejects["import-rejects.csv"]
    report --> reportFile["import-report.md"]
```

The files are loaded unchanged into staging tables, and SQL then converts types, time zones and customers in one
step. Every domain insert uses `ON CONFLICT DO NOTHING`, so repeating the import leaves existing rows as they are.
Rows that refer to a rejected row, such as the items of a skipped order, are left out and counted in the report.

## Order lifecycle

```mermaid
stateDiagram-v2
    [*] --> created
    created --> approved
    created --> canceled
    approved --> invoiced
    approved --> canceled
    approved --> unavailable
    invoiced --> processing
    invoiced --> canceled
    invoiced --> unavailable
    processing --> shipped
    processing --> canceled
    processing --> unavailable
    shipped --> delivered
    shipped --> canceled
    delivered --> [*]
    canceled --> [*]
    unavailable --> [*]
```

`OrderStatus` holds these transitions and `Order.changeStatus` enforces them; any other change is answered with
409, including a change to the current status. Entering `approved`, `shipped` or `delivered` records the time in
`approved_at`, `delivered_to_carrier_at` or `delivered_to_customer_at`. Imported orders keep the status and
timestamps of the source, even where they do not fit this lifecycle.

## Order detail cache

`GET /api/orders/{id}` reads through a cache in Redis. The cache holds the response record as JSON under the order id
for up to ten minutes and is shared by all callers, so the check whether this caller may see the order comes after the
cache read, on every request. Lists are not cached.

```mermaid
flowchart LR
    request["GET /api/orders/{id}"] --> service["OrderService.get"]
    service --> reader["OrderDetailReader"]
    reader --> hit{"In Redis?"}
    hit -- yes --> check{"May the caller<br/>see it?"}
    hit -- "no, or Redis is down" --> db[("PostgreSQL")]
    db --> put["Put into Redis"]
    put --> check
    check -- yes --> ok["200 with the order"]
    check -- no --> notFound["404"]
    change["POST status change"] --> commit["Commit in PostgreSQL"]
    commit --> evict["Evict from Redis"]
```

A status change reads the order from the database, never from the cache, and evicts the cached order after its commit.
The cache is optional: if Redis fails, requests use the database, and the health endpoint stays up.
`spring.cache.type=none` switches it off. In rare cases a cached order can be out of date for up to ten minutes; see
[performance.md](performance.md#when-the-cache-can-be-out-of-date).

## Security

Keycloak authenticates the users and issues JWT access tokens. The service is an OAuth2 resource server: it keeps no
sessions and has no user table. A token carries the user's realm roles and, copied from user attributes that only
Keycloak admins can edit, the `customer_id` or `seller_id` the user acts for.

```mermaid
sequenceDiagram
    actor User
    participant Client as Client (Swagger UI, curl)
    participant Keycloak
    participant API as Order service
    participant DB as PostgreSQL
    User->>Client: Log in
    Client->>Keycloak: Request a token
    Keycloak-->>Client: Access token (JWT signed by the realm)
    Client->>API: GET /api/orders/{id} with the bearer token
    opt Signing keys not cached
        API->>Keycloak: Fetch the realm's public keys (JWKS)
        Keycloak-->>API: Public keys
    end
    API->>API: Check signature, issuer, expiry and audience
    Note over API: Invalid token: 401
    API->>API: Check the role for this endpoint
    Note over API: Unsuitable role or missing id claim: 403
    API->>DB: Load the order (or take it from the cache)
    DB-->>API: Order
    API->>API: Check that the caller may see it
    Note over API: Not visible: 404
    API-->>Client: 200 with the order
```

The filter chain checks the token and the role before the request body is read. The rules about single orders are in
`OrderAccess` in the application layer, which gets the caller as an `Actor` and does not depend on Spring Security.

| Operation | CUSTOMER | SELLER | ADMIN |
|---|---|---|---|
| Create an order | for themselves | no | for anyone |
| Get or list orders | own orders | orders with at least one of their lines | all |
| Change to `approved` or `delivered` | no | no | yes |
| Change to `invoiced`, `processing`, `shipped` or `unavailable` | no | if every line is theirs | yes |
| Change to `canceled` | own orders, until they are shipped | no | yes |

A user with several roles has the rights of all of them. The admin stands in for the payment provider and the carrier,
which are not part of this system. An order the caller may not see is answered with 404, exactly like one that does not
exist, so the API does not reveal which ids are real.

A status change is checked in this order:

1. The caller can see the order, otherwise 404.
2. The lifecycle allows the change, otherwise 409: nobody could make it now.
3. The caller is permitted to make it, otherwise 403: somebody else could.
