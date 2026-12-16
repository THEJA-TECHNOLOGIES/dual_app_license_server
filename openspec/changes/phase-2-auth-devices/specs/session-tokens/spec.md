# Spec Delta

## ADDED Requirements

### Requirement: Token pair on sign-in
Every successful sign-in SHALL return an ES256 access token (15 minutes, claims `sub`, `did`, `plan`, header `kid`) and an opaque refresh token (60 days) bound to the device. Only a SHA-256 hash of the refresh token SHALL be stored.

#### Scenario: Access token contents
- **WHEN** the access token is decoded
- **THEN** it has `alg` ES256, a `kid`, and `sub`, `did`, `plan`, `exp` 15 minutes after `iat`

### Requirement: Refresh rotation with reuse detection
`POST /v1/auth/refresh` SHALL return a new pair and retire the presented refresh token. Presenting a retired token SHALL revoke every token in its family.

#### Scenario: Normal refresh
- **WHEN** a valid, unused refresh token is posted
- **THEN** a new pair is returned and the old token cannot be used again

#### Scenario: Reuse
- **WHEN** an already-used refresh token is posted
- **THEN** the response is 401 `/problems/token-reused` and the newest token of that family no longer works

### Requirement: Logout
`POST /v1/auth/logout` with a valid access token SHALL revoke the device's refresh tokens.

#### Scenario: After logout
- **WHEN** the device's refresh token is used after logout
- **THEN** the response is 401
