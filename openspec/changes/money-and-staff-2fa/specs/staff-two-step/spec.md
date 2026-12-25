# Spec Delta

## Purpose
How Theja staff choose, use, replace, remove and reset an authenticator app, and how sign-in and sensitive actions work for staff without one.

## ADDED Requirements

### Requirement: Choice at sign-in
After a good email code, staff without an authenticator SHALL get `next: CHOOSE` with a `pendingToken`, a new secret and its otpauth URI, and SHALL either finish enrolment with `POST /admin/v1/auth/totp` or start the session with `POST /admin/v1/auth/skip-totp`. Either makes an INVITED member ACTIVE. The secret SHALL become active only with a good code from it. Staff with an authenticator SHALL get `next: TOTP`.

#### Scenario: Skipping
- **WHEN** an INVITED member skips
- **THEN** they are ACTIVE and signed in without an authenticator, and their next sign-in offers the choice again

#### Scenario: Skipping is not a way around an authenticator
- **WHEN** skip-totp is called with the pending token of a `next: TOTP` sign-in, or the member has got an authenticator since the token was issued
- **THEN** the response is 401 `/problems/invalid-pending-sign-in`

#### Scenario: Authenticator required
- **WHEN** `app.admin.require-totp` is true
- **THEN** `next` is ENROLL instead of CHOOSE and skip-totp is 403 `/problems/totp-enrolment-required`

### Requirement: Step-up by email
`POST /admin/v1/auth/step-up/email` (signed-in staff, 5 per hour) SHALL email a 6-digit code (10 minutes, 5 tries, single use). Sensitive actions SHALL accept it in `totpCode` from staff without an authenticator, and SHALL NOT accept it from staff with one, except to replace or remove that authenticator.

#### Scenario: Staff with an authenticator
- **WHEN** they send an emailed code for a refund
- **THEN** the response is 401 `/problems/step-up-required`

#### Scenario: Code used twice
- **WHEN** an emailed code that worked is sent again
- **THEN** the response is 401 `/problems/step-up-required`

### Requirement: My security
Signed-in staff SHALL see whether they have an authenticator, since when, and their live sessions. They SHALL be able to add or replace it (step-up, then a good code from the new secret; audited `staff.totp-enrol` or `staff.totp-replace`) and remove it (step-up; audited `staff.totp-remove`). The old authenticator SHALL keep working until the new one is confirmed.

#### Scenario: Removal while required
- **WHEN** `app.admin.require-totp` is true and a member removes their authenticator
- **THEN** the response is 409 `/problems/totp-required`

### Requirement: Owner reset
An OWNER SHALL be able, with step-up and a reason, to clear another member's authenticator, which ends all their sessions and unfinished sign-ins, emails them, and is audited `staff.totp-reset`. Resetting one's own SHALL be 409 `/problems/self-change-not-allowed`.

#### Scenario: Lost phone
- **WHEN** an Owner resets a member
- **THEN** the member's sessions stop at once and their next sign-in needs only the email code
