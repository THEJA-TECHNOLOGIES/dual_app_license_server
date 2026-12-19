## ADDED Requirements

### Requirement: Staff email code sign-in
`POST /admin/v1/auth/email/start` SHALL always answer 202 with no body and SHALL email a 6-digit code (10 minutes, 5 tries) only to INVITED or ACTIVE staff in `app.admin.allowed-domain`, or to the bootstrap Owner email while there is no OWNER. `POST /admin/v1/auth/email/verify` SHALL return a pending token with `next: TOTP` or `ENROLL`; a wrong code SHALL be 401 `/problems/invalid-code`. Staff codes SHALL never verify on `/v1` and user codes SHALL never verify on `/admin/v1`.

#### Scenario: Same answer for everyone
- **WHEN** staff, a non-staff email, an email outside the domain and a disabled staff email ask for a code
- **THEN** each gets 202 with no body and only the staff email gets a code

#### Scenario: Codes don't cross
- **WHEN** a staff code is sent to `/v1/auth/email/verify`
- **THEN** it is 401 `/problems/invalid-code`
