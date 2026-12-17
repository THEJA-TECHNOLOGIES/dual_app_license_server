# Spec Delta

## Purpose

Lets browser clients on configured origins call the API, while mobile and desktop apps (which do not use CORS) are unaffected and production allows no origin unless one is configured.

## ADDED Requirements

### Requirement: Configured CORS origins
The service SHALL answer CORS requests according to `app.cors` (allowed origins, methods, headers, credentials, max age). The default configuration allows `http://localhost:3000`; under profile `prod` no origin is allowed unless `APP_CORS_ALLOWED_ORIGINS` is set.

#### Scenario: Allowed origin preflight
- **WHEN** a browser sends a preflight from an allowed origin
- **THEN** the response allows that origin and method

#### Scenario: Unknown origin
- **WHEN** a browser sends a preflight from an origin that is not configured
- **THEN** the request is refused with 403
