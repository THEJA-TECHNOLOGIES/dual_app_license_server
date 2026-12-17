# Spec Delta

## Purpose

Issues signed license tokens that the apps verify offline to unlock plan features.

## ADDED Requirements

### Requirement: Issue a license
`POST /v1/licenses` with an access token and no body SHALL return `{license, plan, limits, expiresAt, graceUntil, serverTime}` for the calling user and device, using the user's current plan and edition from the database. It SHALL be limited to 60 calls per hour per device (429 `/problems/rate-limited`).

#### Scenario: License for the caller's device
- **WHEN** a signed-in user calls `POST /v1/licenses` from device A
- **THEN** the license's `did` is A, never another of the user's devices

#### Scenario: Rate limit
- **WHEN** a device calls it a 61st time within an hour
- **THEN** the response is 429

### Requirement: License token contents
The license SHALL be an ES256 JWT signed with the access-token signing key and `kid`, header `typ: license+jwt`, with claims `iss`, `sub` (user), `did` (device), `ed` (edition), `plan`, `lim` (`linkedAccounts`, `devices` as numbers with -1 unlimited; `desktop`, `sync`, `loginSync` as booleans), `iat`, `exp` = `iat` + `app.license.valid-for` (default 7 days), `grace` = `exp` + `app.license.grace` (default 14 days, epoch seconds) and `jti`.

#### Scenario: Free and Plus claims
- **WHEN** a free user and a plus user each get a license
- **THEN** each token carries its plan's limits and verifies with the JWKS key

### Requirement: License is not an access token
The API SHALL refuse a token with `typ: license+jwt` as a bearer token.

#### Scenario: License as bearer
- **WHEN** a license is sent as `Authorization: Bearer`
- **THEN** the response is 401

### Requirement: License records
Every issued license SHALL be saved in `licenses` with id (= `jti`), userId, deviceId, planCode, issuedAt, expiresAt and revokedAt (null), indexed by userId and removed 90 days after `expiresAt`.

#### Scenario: Saved
- **WHEN** a license is issued
- **THEN** a record with its `jti` and those fields exists
