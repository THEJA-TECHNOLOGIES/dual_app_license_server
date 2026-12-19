## Purpose

Closing a Business: the Owner asks from the Business console, Theja staff delete it with step-up, and the Business remains only as a tombstone kept for invoices and tax.

## ADDED Requirements

### Requirement: Owner deletion request
`POST /v1/business/deletion-request {reason}` SHALL be allowed only for the Business's Owner; other roles get the existing 403 for a missing Business role. `reason` SHALL be 5 to 500 characters after trimming (else 400 on `reason`). The request SHALL:
- set `deletionRequestedAt` (now) and `deletionRequestReason` on the Business;
- audit `business.deletion-request` (scope BUSINESS, the reason as the audit reason);
- answer 204.

While a request is pending (`deletionRequestedAt` set and the Business not deleted), another request SHALL be 409 `/problems/deletion-already-requested` and change nothing. `GET /v1/business` SHALL include `deletionRequestedAt` (null when none).

#### Scenario: Owner requests deletion
- **WHEN** the Owner posts a reason of 5 to 500 characters
- **THEN** the answer is 204, `GET /v1/business` shows `deletionRequestedAt`, and the Business audit has `business.deletion-request`

#### Scenario: Not the Owner
- **WHEN** an Admin or Billing member posts a deletion request
- **THEN** the answer is 403 and nothing changes

#### Scenario: Second request
- **WHEN** the Owner posts again while a request is pending
- **THEN** the answer is 409 `/problems/deletion-already-requested`

### Requirement: Support is told about a request
After a deletion request is saved, an email SHALL go to `app.mail.support-email` with the Business name and id and the reason. When `app.mail.support-email` is empty or unset, no email is sent and the request still succeeds. A failed send SHALL only be logged.

#### Scenario: Support email set
- **WHEN** `app.mail.support-email` is set and the Owner requests deletion
- **THEN** one email goes to that address naming the Business and its id

#### Scenario: Support email empty
- **WHEN** `app.mail.support-email` is empty and the Owner requests deletion
- **THEN** no email is sent and the answer is still 204

### Requirement: Theja Admin sees requests
The Theja Admin Businesses list rows and the Business detail SHALL include `deletionRequestedAt`. The list SHALL accept `deletionRequested=true`, returning only Businesses with `deletionRequestedAt` set, newest first as today, combinable with the other filters. Deleted Businesses SHALL stay listed and readable, with status `DELETED` and `deletedAt`.

#### Scenario: Filter by request
- **WHEN** staff list Businesses with `deletionRequested=true`
- **THEN** only Businesses with a pending or completed request are returned, each with `deletionRequestedAt`

### Requirement: Theja Admin deletes a Business
`DELETE /admin/v1/businesses/{id} {reason, totpCode, confirmName}` SHALL be allowed only for staff OWNER (else 403 `/problems/admin-role-required`) with step-up TOTP (as for other step-up actions). `confirmName` SHALL equal the Business name exactly (else 400 on `confirmName`), and `reason` follows the usual admin reason rule. It works with or without a deletion request. An unknown id is 404, and an already deleted Business is 404 as well. On success (204) it SHALL:
- remove every member, Owner included, as a normal member removal does: membership and workspace roles deleted, the user left as a removed member who can't sign in, app devices wiped and all devices revoked;
- delete the Business's pending invites;
- delete its workspaces, mark their linked accounts deleted (tombstones, version raised) and remove the matching `linked_account_devices` rows;
- keep the Business as a tombstone with status `DELETED` and `deletedAt` set. `name`, `legalName`, `gstin`, `address`, `billingEmail`, `planCode`, `seats`, `deletionRequestedAt` and `deletionRequestReason` are kept; `contactPhoneEnc`, `logoUrl` and `policy` are cleared;
- keep the Business's audit events, and audit `business.delete` with actor type STAFF, scope THEJA and the Business id.

#### Scenario: Delete with confirmation
- **WHEN** a staff OWNER deletes a Business with a valid TOTP code, a reason and its exact name
- **THEN** the answer is 204, no members, pending invites or workspaces remain for it, its linked accounts are tombstones, and the Business has status DELETED with the kept fields and the cleared ones

#### Scenario: Wrong name
- **WHEN** `confirmName` differs from the Business name
- **THEN** the answer is 400 on `confirmName` and nothing changes

#### Scenario: Not staff OWNER or no step-up
- **WHEN** a SUPPORT staff member calls it, or an OWNER sends a wrong TOTP code
- **THEN** it is refused (403 `/problems/admin-role-required`, or the existing step-up error) and nothing changes

#### Scenario: Former members
- **WHEN** a member of a deleted Business signs in to the app or the console, or refreshes
- **THEN** they are refused as any removed member is, and their devices are wiped

### Requirement: A deleted Business is refused
Wherever a suspended Business is refused, a deleted one SHALL be refused with 403 `/problems/business-deleted`: joining by invite, app and console sign-in, refresh, the token check and `/v1/business` calls. Theja Admin SHALL still read it (list, detail, members, workspaces, audit). Theja Admin writes that change a Business (plan, limits, status, Owner, invite resend, profile) SHALL be 404 for a deleted one. Onboarding keeps today's email rules, so the former Owner's email is free again only if that user is deleted.

#### Scenario: Account still linked to a deleted Business
- **WHEN** a user whose membership still points to a DELETED Business calls `/v1/business` or signs in to the console
- **THEN** the answer is 403 `/problems/business-deleted`

#### Scenario: Theja Admin reads a deleted Business
- **WHEN** staff open a deleted Business's detail and audit
- **THEN** they get status DELETED, `deletedAt` and the kept fields, and the audit includes `business.delete`

### Requirement: Counts leave out deleted Businesses
Theja Admin analytics, the dashboard and the daily stats snapshot SHALL leave out Businesses with status DELETED: no Business counts, no seats, no workspaces at limit, and no new Businesses per day.

#### Scenario: Deleted Business not counted
- **WHEN** a Business is deleted and the analytics Businesses tab or the dashboard is read
- **THEN** its counts by status, its seats and its new-Business day leave it out
