# Spec Delta

## ADDED Requirements

### Requirement: Device registered at sign-in
Sign-in SHALL register the device by its install id; signing in again from the same install SHALL reuse the device record.

#### Scenario: Same install signs in twice
- **WHEN** the same installId signs in again
- **THEN** no new device is created

### Requirement: Device limit
A new device SHALL be refused with 409 `/problems/device-limit`, listing the user's active devices, when the user already has as many active devices as the plan allows (Free 1, Plus 2, Pro 3, from configuration).

#### Scenario: Free user, second device
- **WHEN** a Free user with one active device signs in on a new install
- **THEN** the response is 409 with the existing device listed and no tokens

### Requirement: List and remove devices
`GET /v1/devices` SHALL list the caller's active devices; `DELETE /v1/devices/{id}` SHALL revoke one of them and its refresh tokens; access tokens for a revoked device SHALL be rejected.

#### Scenario: Remove other device
- **WHEN** a user deletes another of their devices
- **THEN** it disappears from the list and requests with its access token return 401

#### Scenario: Someone else's device
- **WHEN** a user deletes a device id that is not theirs
- **THEN** the response is 404
