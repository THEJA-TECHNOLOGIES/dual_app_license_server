# Spec Delta

## MODIFIED Requirements

### Requirement: Deny by default
Requests to `/v1/auth/**` SHALL be allowed without credentials. Every other API request SHALL require a valid access token whose device is not revoked, else 401 problem details. HTTP Basic, form login and generated passwords stay disabled.

#### Scenario: Request to an API route
- **WHEN** a client calls `GET /v1/me` on port 8080 without credentials
- **THEN** the response is 401

#### Scenario: No generated password
- **WHEN** the service starts
- **THEN** the log contains no generated security password

#### Scenario: Public auth route
- **WHEN** a client calls `POST /v1/auth/email/start` without credentials
- **THEN** the request is processed

#### Scenario: Protected route without token
- **WHEN** a client calls `GET /v1/me` without a token
- **THEN** the response is 401 problem details

#### Scenario: Protected route with valid token
- **WHEN** a client calls `GET /v1/me` with a valid access token
- **THEN** the response is 200 with the user's id, email and plan
