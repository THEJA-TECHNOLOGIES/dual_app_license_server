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
- **THEN** the response is 409 with the existing device listed, a `pendingSignIn` value, and no tokens

### Requirement: Finish sign-in by removing a device
The 409 device-limit response SHALL carry a `pendingSignIn` value, valid for 5 minutes and usable once, stored only as a SHA-256 hash. `POST /v1/auth/complete` with `pendingSignIn` and `removeDeviceId` SHALL revoke that device and its refresh tokens, register the new device, and return tokens, without the user signing in again.

#### Scenario: Remove a device and finish
- **WHEN** a client posts a valid `pendingSignIn` and the id of one of the user's active devices
- **THEN** that device is revoked with its refresh tokens, the new device is registered, and the response is 200 with tokens

#### Scenario: Pending sign-in reused or expired
- **WHEN** a `pendingSignIn` that was already used, or is older than 5 minutes, is posted
- **THEN** the response is 401 `/problems/invalid-pending-sign-in`

#### Scenario: Device not the user's
- **WHEN** `removeDeviceId` is not an active device of the pending user
- **THEN** the response is 404 and the `pendingSignIn` remains usable until it expires

### Requirement: List and remove devices
`GET /v1/devices` SHALL list the caller's active devices; `DELETE /v1/devices/{id}` SHALL revoke one of them and its refresh tokens, and `POST /v1/auth/logout` SHALL do the same for the calling device; access tokens for a revoked device SHALL be rejected.

#### Scenario: Remove other device
- **WHEN** a user deletes another of their devices
- **THEN** it disappears from the list and requests with its access token return 401

#### Scenario: Logout frees the slot
- **WHEN** a Free user at the device limit logs out on their device
- **THEN** that device leaves the list and a sign-in on a new install succeeds without a 409

#### Scenario: Someone else's device
- **WHEN** a user deletes a device id that is not theirs
- **THEN** the response is 404
