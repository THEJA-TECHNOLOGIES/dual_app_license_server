## ADDED Requirements

### Requirement: Member devices for admins
Admins SHALL see a member's profile, workspace roles, app devices and device limit, sign out one device, and sign out all app devices (console sessions kept). Nobody SHALL act on the Owner except the Owner on themself; Admins SHALL not act on other Admins.

#### Scenario: Sign out everywhere
- **WHEN** an admin signs a member out of all devices
- **THEN** the member's app devices are revoked and their console sessions stay

### Requirement: Remote wipe
Wiping SHALL set `wipeRequestedAt` on the member's active app devices and revoke them. A refresh with a token issued before the wipe SHALL answer 403 `/problems/device-wiped` and record `wipeDeliveredAt` the first time. Removing a member SHALL also wipe; suspending SHALL not. Signing in again from a wiped install SHALL work.

#### Scenario: Wiped phone reconnects
- **WHEN** a wiped device refreshes
- **THEN** the response is 403 `/problems/device-wiped`

### Requirement: Devices using a linked account
A Business member SHALL record from Dual App (not WEB, 400) that a device uses a linked account they can use (PUT, DELETE; idempotent). Rows SHALL be deleted when the device is revoked or wiped and when the linked account is deleted. Workspace linked-account responses SHALL include `devicesUsing`.

#### Scenario: Device revoked
- **WHEN** a device using a linked account is signed out
- **THEN** `devicesUsing` drops by one
