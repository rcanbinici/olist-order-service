# ADR-0005: Security

Date: 2026-12-25 · Status: accepted

## Context

The API from ADR-0004 was open to anyone. It needs to know who is calling and decide, per request and per order,
what that caller may do. Olist is a marketplace with three kinds of users: customers who buy, sellers who fulfil
order lines, and staff. Three facts from the data shaped the rules:

- **Orders can have several sellers.** 1,278 of the 98,666 orders with lines (1.3%) contain lines from more than
  one seller, up to five.
- **Sellers differ greatly in size.** The busiest seller has 1,854 orders; 571 sellers have exactly one.
- **The status is per order, not per seller.** There is one lifecycle for the whole order, not one per shipment.

The service should not manage users or passwords itself.

## Decision

1. **Keycloak is the identity provider.** It runs in `compose.yaml` and imports a realm file committed in the
   repository, with the realm roles CUSTOMER, SELLER and ADMIN, four demo users and two public clients:
   one for Swagger UI (authorization code with PKCE, S256) and one for curl and tests that allows direct
   username/password login. The second client, the demo users and their passwords are for local development only
   and are labelled so in the realm file and the README.

2. **The service is a stateless OAuth2 resource server.** Every request under `/api` needs a JWT access token. The
   service checks its signature against the realm's published keys, its issuer, its expiry and its audience
   (`olist-order-service`), so a valid token issued for another client of the same realm is rejected. There are no
   sessions and no cookies, so CSRF protection is disabled: another site cannot make a browser attach the token.
   Health, the OpenAPI document and Swagger UI are public; so is the protected-resource metadata
   (`/.well-known/oauth-protected-resource`) that Spring Security serves and names in the 401 header. Everything
   else outside `/api` is denied.

3. **The token says who the caller is.** Realm roles become `ROLE_*` authorities. The customer or seller a user acts
   for comes from the claims `customer_id` and `seller_id`, copied from Keycloak user attributes. The realm's user
   profile declares both attributes as readable and editable by admins only; an attempt by a user to change their
   own `customer_id` through Keycloak's account API is rejected. A mapping table in this service's database was the
   alternative; it would have added a migration and the problem of keeping two user stores in step.

4. **Authorization happens in two places.**
   - The **security filter chain** checks the role per endpoint (`POST /api/orders` needs CUSTOMER or ADMIN, the
     rest of `/api` any of the three) and that a CUSTOMER or SELLER token carries its id claim. It runs before the
     request body is read, so a caller without the role gets 403, not a validation error. `@PreAuthorize` on the
     controller was rejected because it runs after the body has been validated.
   - The **application layer** decides per order, in `OrderAccess`. It receives the caller as a plain `Actor`
     record (user id, roles, customer id, seller id), built from the token in the API layer, so the rules do not
     depend on Spring Security and are unit tested directly. `@PostAuthorize` was not used: on a method that
     changes data it checks after the change has been made.

5. **The rules:**

   | | CUSTOMER | SELLER | ADMIN |
   |---|---|---|---|
   | Create an order | for their own customer id | no | for anyone |
   | See and list orders | their own | orders with at least one of their lines | all |
   | Change to approved or delivered | no | no | yes |
   | Change to invoiced, processing, shipped or unavailable | no | if every line of the order is theirs | yes |
   | Change to canceled | their own, until shipped | no | yes |

   A user with several roles has the rights of all of them. The admin stands in for the payment provider (approved)
   and the carrier (delivered), which are not part of this system.

6. **An order the caller may not see is answered with 404**, exactly like an order that does not exist. A 403 would
   confirm that the id is real and let a caller probe for valid ids (broken object level authorization, the first
   item of the OWASP API Security Top 10). In lists the same visibility rule is part of the query; for sellers it is
   an `EXISTS` subquery on order lines, because a join would repeat orders with several of their lines and make the
   page counts wrong.

7. **A status change is checked in a fixed order:** visible (else 404), allowed by the lifecycle (else 409), permitted
   for this caller (else 403). A 409 then means that nobody could make this change now; a 403 means that the
   lifecycle allows it, but not for this caller. Creating an order for another customer is checked before the
   referenced ids, so a 422 cannot reveal whether another customer exists.

8. **401 and 403 are RFC 9457 problems** like every other error, with the `WWW-Authenticate` header of the bearer
   token scheme. The handler for unexpected errors passes security exceptions on to Spring Security, so they can
   never become a 500, and denied requests are not logged as warnings.

9. **Three kinds of tests**, each proving something different:

   | Test | Token | What it proves |
   |---|---|---|
   | Controller slice tests | mock JWT with authorities set directly | the filter chain rules and the error format |
   | Integration test over HTTP | signed in the test with its own RSA key | role mapping, expired and foreign tokens, the visibility queries |
   | Keycloak integration test | real token from Keycloak in Testcontainers | issuer, audience and signature checks, and the committed realm file |

   The matrix of rule 5 is a unit test of the application layer with the expected results written out, not derived
   from the production code.

## Consequences

- **Verified:** 232 unit and 46 integration tests pass. On the imported data a customer reads their order and gets 404
  for another customer's; all 1,854 orders listed for the demo seller contain one of their lines, without
  duplicates; a token without a valid signature or for another audience is rejected; Swagger UI logs in with PKCE
  through the real Keycloak page; a user cannot edit their own `customer_id`.
- **Multi-seller orders need an admin.** Because the status belongs to the whole order, only an admin can move the 1.3%
  of orders with several sellers. A real marketplace would split an order into one shipment per seller, each with
  its own status.
- **Sellers see whole orders.** A seller on a multi-seller order also sees the other sellers' lines, the payments and
  the delivery address. A seller-specific view with only their lines and the shipping address would follow the
  principle of data minimisation better.
- **The admin is a stand-in.** Payment confirmation and delivery are made by a person with the ADMIN role. With events
  (outbox) these could become service accounts that use the client credentials flow. Since
  [ADR-0007](0007-order-events.md) the replayer is one: the confidential client `olist-replayer`.
- **The Keycloak setup is for development only:** plain HTTP, Keycloak's internal database, a client with
  password login, and demo users with known passwords. A shared environment would need TLS, an external database,
  no password-login client and real user management. The realm file is imported only when the realm does not exist,
  so the container must be recreated after the file changes.
- **Smaller points:** tokens are valid for five minutes and the curl examples fetch a new one each time; Spring Boot's
  internal `/error` path falls under "everything else denied", which only matters for errors raised outside Spring
  MVC.
