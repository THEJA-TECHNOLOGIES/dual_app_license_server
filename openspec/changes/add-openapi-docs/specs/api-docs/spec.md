# Spec Delta

## Purpose

Publishes an OpenAPI description of the `/v1` API, generated from the code, for app developers: browsable locally through Swagger UI, never served in production, and checked in as `docs/openapi.yaml` that always matches the code.

## ADDED Requirements

### Requirement: Generated API description
When docs are enabled, the service SHALL serve the OpenAPI document at `/v3/api-docs` (JSON) and `/v3/api-docs.yaml`, and Swagger UI at `/swagger-ui.html`, without authentication. The document SHALL be titled "Dual App License Server", SHALL declare a bearer-JWT security scheme, SHALL mark every endpoint that needs an access token with it, and SHALL list for each endpoint every status it returns, naming each `/problems/*` type.

#### Scenario: Docs locally
- **WHEN** a client fetches `/v3/api-docs` without a token while docs are enabled
- **THEN** the response is 200 with the title "Dual App License Server" and a bearer security scheme

#### Scenario: Protected endpoints marked
- **WHEN** the document is read
- **THEN** `GET /v1/me`, `GET /v1/devices`, `DELETE /v1/devices/{id}` and `POST /v1/auth/logout` require the bearer scheme, and the other `/v1/auth/*` endpoints do not

### Requirement: No docs in production
Under profile `prod` the API document and Swagger UI SHALL NOT be served, and their paths SHALL NOT be opened in security.

#### Scenario: Docs disabled
- **WHEN** docs are disabled and a client fetches `/v3/api-docs` or `/swagger-ui.html` without a token
- **THEN** the response is 401, as for any unknown protected route

### Requirement: Checked-in spec matches the code
`docs/openapi.yaml` SHALL equal the document generated from the code; the build SHALL fail when it does not.

#### Scenario: Spec out of date
- **WHEN** `./mvnw verify` runs and the generated document differs from the committed `docs/openapi.yaml`
- **THEN** the test writes the new document to `docs/openapi.yaml` and fails, asking for it to be committed
