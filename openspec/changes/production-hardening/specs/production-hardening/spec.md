## ADDED Requirements

### Requirement: Client IP from our proxy
With `app.trust-proxy=true` the client IP SHALL be the `X-Forwarded-For` entry `app.trusted-proxy-hops` from the right, or the socket address when there are fewer entries; caller-written entries SHALL be ignored.

#### Scenario: Spoofed first entry
- **WHEN** a request arrives with `X-Forwarded-For: 1.2.3.4, 203.0.113.7` and one trusted hop
- **THEN** the client IP is `203.0.113.7`

### Requirement: Production settings and build
Under `prod`, startup SHALL fail without `APP_MAIL_SITE_URL` and `APP_JWT_ISSUER`; committed config SHALL keep dev tools off and send no email; the CI build SHALL use no secrets.

#### Scenario: Missing issuer
- **WHEN** the app starts under `prod` without `APP_JWT_ISSUER`
- **THEN** startup fails naming it
