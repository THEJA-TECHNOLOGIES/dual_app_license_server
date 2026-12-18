# Spec Delta

## Purpose

The Business profile, its members and roles.

## ADDED Requirements

### Requirement: Profile
`GET /v1/business` (any member) SHALL return the profile, plan, limits with overrides applied, seats `{total, used, invited, free}`, status and the caller's role; `PATCH /v1/business` (Owner) SHALL change company fields only. The Business SHALL always be the caller's own.

#### Scenario: Seats
- **WHEN** a business-free Business has its Owner and one pending invite
- **THEN** seats are total 2, used 1, invited 1, free 0

### Requirement: Members
`GET /v1/business/members` (Owner, Admin) SHALL list members (name, email, role, status, app device count, last active day) and pending invites; Billing SHALL get names and roles only. A member of another Business SHALL be 404 on every member endpoint.

#### Scenario: Billing view
- **WHEN** a Billing member lists members
- **THEN** no emails are returned

### Requirement: Roles, suspension and removal
Only the Owner SHALL grant or remove ADMIN or BILLING; nobody SHALL set OWNER except by transfer; the Owner SHALL never be changed, suspended or removed (409); Admins SHALL not act on other Admins. Suspend SHALL keep the seat and revoke all devices; remove SHALL delete the membership, revoke all devices, disable the user and free the seat. Violations SHALL be 403 `/problems/business-role-required` or 409, never 500.

#### Scenario: Remove
- **WHEN** an Admin removes a member
- **THEN** the member's devices are revoked, the user is disabled and the seat is free

### Requirement: Transfer ownership
`POST /v1/business/transfer-owner` (Owner) SHALL make an ACTIVE ADMIN or BILLING member the Owner and the caller an Admin, updating `ownerUserId`, in one transaction; any other target SHALL be 409 `/problems/invalid-transfer-target`.

#### Scenario: Swap
- **WHEN** the Owner transfers to an Admin
- **THEN** the Admin is OWNER and the former Owner is ADMIN

### Requirement: What the app sees
For members the access token SHALL carry `biz` and `brole` (when set), `/v1/me` SHALL include `business {id, name, role, status}` (null for Personal), and personal `/v1/linked-accounts` SHALL be 403 `/problems/personal-only`.

#### Scenario: Me
- **WHEN** a member calls `/v1/me`
- **THEN** `business` names their Business and role
