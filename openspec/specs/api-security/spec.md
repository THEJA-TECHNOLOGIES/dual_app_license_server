# api-security Specification

## Purpose

Sets the access-control baseline for the licensing server's HTTP routes and the shape of refusals; later phases extend it with access-token authentication.

## Requirements

### Requirement: Deny by default
Until token authentication exists, the service SHALL refuse every request on the API port with 401, and SHALL NOT offer HTTP Basic or form login or log a generated password.

#### Scenario: Request to an API route
- **WHEN** a client calls `GET /v1/me` on port 8080 without credentials
- **THEN** the response is 401

#### Scenario: No generated password
- **WHEN** the service starts
- **THEN** the log contains no generated security password

### Requirement: Refusals use problem details
Error responses from the API SHALL use the RFC 9457 problem-details format with content type `application/problem+json`.

#### Scenario: Refused request body
- **WHEN** a request is refused with 401
- **THEN** the body is a problem-details object with `status` 401 and a `title`
