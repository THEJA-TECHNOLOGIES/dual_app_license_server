## ADDED Requirements

### Requirement: Staff sign-in with Google and TOTP
Staff SHALL sign in with a Google ID token from the allowed Workspace domain (`hd`, email domain and `email_verified`, else 403 `/problems/admin-domain-not-allowed`) followed by a TOTP code. Unknown and disabled staff SHALL get the same 403 `/problems/admin-not-staff`. INVITED staff SHALL enrol a new secret and become ACTIVE with their first good code.

#### Scenario: Wrong codes
- **WHEN** a wrong code is sent five times for one pending sign-in
- **THEN** each is 401 `/problems/invalid-totp` and the pending sign-in no longer works; a pending sign-in is single use, lasts 5 minutes, and a TOTP step is never accepted twice

#### Scenario: First sign-in enrols
- **WHEN** an INVITED staff member signs in with Google
- **THEN** the response has `next: ENROLL`, an `otpauthUri` and a `secret`, and a good code then returns tokens and makes them ACTIVE

#### Scenario: Bootstrap Owner
- **WHEN** `bootstrap-owner-email` signs in with Google and there is no OWNER
- **THEN** an INVITED OWNER is created; once an OWNER exists the same sign-in is 403 for an unknown email

### Requirement: Token audiences and sessions
Admin access tokens SHALL be ES256 with `aud: admin`, the staff id as `sub`, the role and a 10-minute life; user access tokens SHALL carry `aud: app`; each audience SHALL be refused on the other API. Refresh SHALL rotate and SHALL be refused after logout, after 8 hours or after 30 minutes idle (401 `/problems/admin-session-expired`).

#### Scenario: Token on the wrong API
- **WHEN** an admin token calls `/v1/me` or a user token calls `/admin/v1/users`
- **THEN** the response is 401

### Requirement: Step-up and IP allow-list
Identifier reveal and staff role change, disable and remove SHALL need a fresh TOTP code in the body (401 `/problems/step-up-required`). When `app.admin.allowed-ips` is set, every `/admin/v1/**` request from another address SHALL be 403 `/problems/admin-ip-not-allowed`. Roles SHALL be checked per endpoint (403 `/problems/admin-role-required`).

#### Scenario: Reveal without a code
- **WHEN** a SUPPORT member reveals an identifier without `totpCode`
- **THEN** the response is 401 `/problems/step-up-required`
