## ADDED Requirements

### Requirement: Search and user views
Staff SHALL search users (email prefix, id), Businesses (name prefix, id) and devices (id, installId), up to 10 of each (`q` at least 2 characters, else 400), list and filter users newest first, and see a user's detail (identities as providers only, Business membership), all devices with wipe status, linked accounts with masked identifiers (OWNER, SUPPORT), recent licenses and the last 90 activity days.

#### Scenario: Masked identifiers
- **WHEN** an OWNER lists a user's linked accounts
- **THEN** a phone `+919876543118` shows as `+91 ••••• ••118` and a username `support` as `su•••••`

### Requirement: Support actions
OWNER and SUPPORT SHALL reveal an identifier (step-up, 20 per hour per staff, audited `identifier.reveal` without the value), disable (revoking all devices; a Business Owner is 409 `/problems/owner-change-not-allowed`) and enable a user, sign out all app devices, and remove one device; FINANCE and VIEWER SHALL get 403.

#### Scenario: Disabled user can't sign in
- **WHEN** a user is disabled
- **THEN** their devices are revoked and their next sign-in is 403 `/problems/account-disabled`
