# Proposal

## Why

Theja staff need an internal console (Theja Admin) to find users, see their devices, linked accounts, licenses and activity, act on them (disable, sign out, remove a device) and manage who on staff can do what, with every action reasoned and audited. Staff are not Dual App users and must never share their tokens or sign-in with them.

## What Changes

- Config `app.admin` (`allowed-domain`, `google-client-ids`, `bootstrap-owner-email`, `allowed-ips`, `console-url`); `allowed-domain` and `google-client-ids` required under `prod`.
- Staff (`staff`, roles OWNER, SUPPORT, FINANCE, VIEWER; INVITED, ACTIVE, DISABLED) and staff sessions (`staff_sessions`, 8 hours, 30 minutes idle); pending sign-ins (`staff_pending_sign_ins`, 5 minutes).
- Staff sign-in under `/admin/v1/auth`: Google (Workspace domain, `hd`, verified email), then TOTP (RFC 6238, enrolment on first sign-in); refresh with rotation; logout. Bootstrap Owner from config when there is no Owner.
- Admin access tokens: ES256 with the existing key, `aud: admin`, 10 minutes. User access tokens gain `aud: app`; each decoder refuses the other audience. A second security filter chain serves `/admin/v1/**`.
- Step-up TOTP for identifier reveal and staff role, disable and remove; optional IP allow-list.
- Reasons (5 to 500 characters) on every admin write; staff actions in `audit_events` with `actorType: STAFF`, `scope: THEJA`; Business console audit keeps showing only `scope: BUSINESS`; `GET /admin/v1/audit-events`.
- Search, users list and detail, devices, linked accounts (masked; audited reveal), licenses, activity; disable, enable, sign-out-all, device remove.
- Staff management (Owner only): list, invite (email), change role or status, remove; last-Owner and self-change protection.

Out of scope: Businesses, site health and notes (part 2); dashboard and analytics; subscriptions, payments, invoices, refunds, complimentary plans; plan editing; view as Business; deleting users; CSV exports; license revoke.

## Capabilities

### New Capabilities
- `admin-sign-in`: staff, sessions, Google + TOTP sign-in, token audiences, step-up, IP allow-list.
- `admin-audit`: reasons, staff audit events and their listing.
- `admin-users`: search and user support actions.
- `admin-staff`: staff management.

### Modified Capabilities
- None archived (Business audit is not archived yet; its console listing gains a scope filter).

## Impact

- New package `admin`; small additions to `SecurityConfig`, `TokenService` (`aud`), `IdTokenDecoders`/`SocialTokenConfig`/`SocialTokenVerifier` (admin Google decoder), `AuditEvent`/`AuditService`, `ErrorCode`, `SignInBudget`, `EmailSender` (staff invite), `RequiredProductionSettings`, `application.yaml`.
- No new dependencies (TOTP with `javax.crypto`, a small CIDR check).
