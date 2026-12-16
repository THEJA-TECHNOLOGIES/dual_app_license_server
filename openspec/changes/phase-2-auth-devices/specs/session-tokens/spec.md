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
`POST /v1/auth/logout` with a valid access token SHALL revoke the calling device and its refresh tokens, exactly as `DELETE /v1/devices/{id}` on that device does, and return 204.

#### Scenario: After logout
- **WHEN** the device's refresh token or access token is used after logout
- **THEN** the response is 401

### Requirement: Disabled accounts are refused
A user whose status is DISABLED SHALL NOT get or keep a session: sign-in (email code, Google, Apple), `POST /v1/auth/complete` and `POST /v1/auth/refresh` SHALL return 403 `/problems/account-disabled` without issuing tokens or changing devices, and requests with an access token of a disabled user SHALL be rejected with 401.

#### Scenario: Sign-in by a disabled user
- **WHEN** a disabled user signs in with a valid code or ID token
- **THEN** the response is 403 `/problems/account-disabled` with no tokens

#### Scenario: Completing a sign-in for a disabled user
- **WHEN** a user who was disabled after hitting the device limit posts a valid `pendingSignIn`
- **THEN** the response is 403 `/problems/account-disabled` and no device is removed

#### Scenario: Refresh by a disabled user
- **WHEN** a disabled user posts a valid refresh token
- **THEN** the response is 403 `/problems/account-disabled`, no replacement refresh token is created, and the posted token is not marked used

#### Scenario: Access token of a disabled user
- **WHEN** a request carries a valid access token for an active device of a user who is now disabled
- **THEN** the response is 401
