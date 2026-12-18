## ADDED Requirements

### Requirement: Console join with an invite
`client: CONSOLE` with `SIGN_UP` SHALL be allowed on email start and verify only when the email has a pending, unexpired invite whose `businessRole` is OWNER, ADMIN or BILLING, or whose `workspaceRoles` contain MANAGER for a non-archived workspace. Verify SHALL require `inviteToken` naming that invite and SHALL join like the app sign-up, on a WEB device. Anything else SHALL be 403 `/problems/not-business-admin`.

#### Scenario: Invited admin joins from the console
- **WHEN** an email invited as ADMIN starts and verifies a CONSOLE SIGN_UP with its `inviteToken` and a `displayName`
- **THEN** the user is created as a member with role ADMIN on a WEB device and gets tokens with `biz` and `brole`

#### Scenario: No console invite
- **WHEN** a CONSOLE SIGN_UP is started for an email with no invite, an expired or used invite, or an invite for a plain member
- **THEN** the response is 403 `/problems/not-business-admin` and no code is sent

### Requirement: Billing members use only the console
Invites with role BILLING SHALL not use a seat. App sign-in and refresh of an app session for a BILLING member SHALL be 403 `/problems/console-only`. Changing a role to BILLING SHALL free the seat and revoke the member's app devices; changing from BILLING to ADMIN or none, or transferring ownership to a Billing member, SHALL take a seat (409 `/problems/not-enough-seats` when none is free). BILLING members SHALL not get workspace roles.

#### Scenario: Billing signs in with Google
- **WHEN** a BILLING member signs in to Dual App
- **THEN** the response is 403 `/problems/console-only`

#### Scenario: Billing becomes Admin without a seat
- **WHEN** the Owner makes a Billing member ADMIN and no seat is free
- **THEN** the response is 409 `/problems/not-enough-seats`

### Requirement: Managers may use the console
Console sign-in SHALL also accept active members with a MANAGER role in a non-archived workspace.

#### Scenario: Manager signs in to the console
- **WHEN** a plain member who manages a workspace requests a CONSOLE sign-in code
- **THEN** the code is sent
