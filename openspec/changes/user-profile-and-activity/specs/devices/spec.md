# Spec Delta

## ADDED Requirements

### Requirement: Device OS version
Device info MAY include `osVersion` (at most 32 characters). It SHALL be saved when the device is registered, refreshed when the same install signs in again, and returned in `GET /v1/devices`.

#### Scenario: OS version listed
- **WHEN** a device signs in with `osVersion` "15"
- **THEN** `GET /v1/devices` lists that device with `osVersion` "15"
