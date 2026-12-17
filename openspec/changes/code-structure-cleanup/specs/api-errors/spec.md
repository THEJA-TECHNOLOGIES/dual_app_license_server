# Spec Delta

## Purpose

Defines one RFC 9457 problem-details format for every error the API returns, with stable `type` URIs, so clients can branch on the case and never see internal details.

## ADDED Requirements

### Requirement: One problem format
Every error response SHALL be `application/problem+json` with `type`, `title`, `status`, `detail` and `instance`; application errors use a `/problems/*` type from a single catalogue, generic HTTP errors use `about:blank`.

#### Scenario: Validation error lists fields
- **WHEN** a request body fails validation
- **THEN** the response is 400 with an `errors` array of `{field, message}` and no submitted values

#### Scenario: Unexpected error
- **WHEN** an unexpected exception occurs while handling a request
- **THEN** the response is 500 problem details with a fixed detail that does not include the exception message

#### Scenario: Security refusal inside a handler
- **WHEN** a handler raises an access-denied or authentication error (for example from method security)
- **THEN** the response is 403 or 401 problem details with the same `type`, `title` and `detail` as the security filter's refusals, not 500
