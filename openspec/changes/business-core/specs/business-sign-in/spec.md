# Spec Delta

## Purpose

Sign-in rules for Business members and the console sign-in.

## ADDED Requirements

### Requirement: Suspended members and Businesses
For a SUSPENDED member, sign-in and refresh SHALL be 403 `/problems/member-suspended` with `reason`; for a SUSPENDED Business, all its members SHALL get 403 `/problems/business-suspended`. The access-token check SHALL refuse them as well.

#### Scenario: Business suspended
- **WHEN** a Business is SUSPENDED
- **THEN** its members' API calls are 403 `/problems/business-suspended`

### Requirement: Console sign-in
Email start and verify SHALL accept `client` `APP` (default) or `CONSOLE`. With CONSOLE only `SIGN_IN` SHALL be allowed (400 otherwise), and only an ACTIVE member with role OWNER, ADMIN or BILLING of a non-suspended Business SHALL get a code or sign in; everyone else, unknown emails included, SHALL get 403 `/problems/not-business-admin`.

#### Scenario: Plain member
- **WHEN** a member without a Business role starts a console sign-in
- **THEN** the response is 403 `/problems/not-business-admin`, the same as for an unknown email

### Requirement: Web devices
Console sign-in SHALL use a device with platform `WEB`. WEB devices SHALL never count toward the device limit and `POST /v1/licenses` SHALL be 403 `/problems/no-license-for-web` for them; app sign-ins SHALL refuse platform WEB (400).

#### Scenario: No license on the web
- **WHEN** a console session calls `POST /v1/licenses`
- **THEN** the response is 403 `/problems/no-license-for-web`
