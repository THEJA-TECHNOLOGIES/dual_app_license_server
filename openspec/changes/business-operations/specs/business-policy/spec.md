## ADDED Requirements

### Requirement: Business policy
Admins SHALL read and replace the policy (`requireLock`, `allowedTypes`, `maxDevicesPerMember`). `maxDevicesPerMember` SHALL be at least 1 and within the plan's device limit, else 400. A workspace linked account SHALL need its type in the Business's and the workspace's allowed types (409 `/problems/type-not-allowed`); workspace types SHALL be a subset of the Business's (400). Narrowing the policy SHALL change nothing that exists.

#### Scenario: Type removed from the policy
- **WHEN** the policy no longer allows INSTAGRAM
- **THEN** adding an INSTAGRAM linked account is 409 and existing ones stay

### Requirement: Policy reaches members
A member's device limit SHALL be the smaller of the plan's and `maxDevicesPerMember` (the existing 409 `/problems/device-limit`). Licenses of Business members SHALL carry `pol` with `requireLock` and `allowedTypes`; `/v1/me` SHALL show the policy. Personal tokens SHALL be unchanged.

#### Scenario: Member over the policy limit
- **WHEN** `maxDevicesPerMember` is 1 and a member signs in on a second device
- **THEN** the response is 409 `/problems/device-limit` listing the active device
