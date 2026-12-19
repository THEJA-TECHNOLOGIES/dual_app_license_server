# Proposal

## Why

Theja Admin part 1 lets staff support users. Staff also need to onboard and run Business customers (profile, plan, seats, limits, suspension, Owner changes), keep internal notes on users and Businesses, and see which websites fail in Dual App so they can mark them supported or not. Staff sign-in also moves from Google to an emailed code, so Theja doesn't need a Google admin web client.

## What Changes

- Staff sign-in by email code: `POST /admin/v1/auth/email/start` (always 202) and `/email/verify`, replacing `POST /admin/v1/auth/google`; staff codes are kept apart from user codes. `app.admin.google-client-ids` and the admin Google decoder are removed. This supersedes the Google step of `admin-access-users`.
- Businesses under `/admin/v1/businesses`: list, onboard (ops; never returns the invite token), detail, profile edit, members, workspaces (identifiers masked; accounts hidden from FINANCE and VIEWER), audit (both scopes).
- Plan and seats (`PUT .../plan`) and limit overrides (`PUT .../limits`) for OWNER and FINANCE.
- Suspend, resume, transfer Owner and resend the Owner invite (ops).
- Internal notes (`notes`) on users and Businesses.
- Site health from `site_failures` (live aggregation) and site support entries (`site_support`), with `GET /v1/site-support` for the apps (ETag).

Out of scope: invoices, seat billing and Grace/Restricted automation, view as Business, deleting a Business, dashboard and analytics, nightly roll-ups.

## Capabilities

### New Capabilities
- `admin-businesses`: Business list, onboarding, detail, edit, members, workspaces, audit, plan, limits, status and Owner actions.
- `admin-notes`: internal notes.
- `site-health`: failure aggregation, site support entries and the app endpoint.

### Modified Capabilities
- `admin-sign-in` (from `admin-access-users`, not archived yet): email code replaces Google.

## Impact

- `admin` package: email sign-in, `AdminBusinessService`/controller, `NoteService`/controller, `SiteHealthService`/controller; `report` package: `SiteSupport` and `GET /v1/site-support`.
- Small additions to `EmailCodeService` (staff codes), `BusinessService` (onboard with a refusal of Personal emails; resend of the Owner invite), `ErrorCode`, `SignInBudget`.
- No new dependencies.
