# Spec Delta

## ADDED Requirements

### Requirement: Request a sign-in code
`POST /v1/auth/email/start` with an email SHALL store a hashed 6-digit code valid for 10 minutes, replace any earlier code for that email, send it by email, and return 202 with the same body whether or not the email belongs to a user.

#### Scenario: Valid email
- **WHEN** a client posts a valid email
- **THEN** the response is 202 and one code is sent to that address

#### Scenario: Invalid email
- **WHEN** the email is malformed
- **THEN** the response is 400 problem details

#### Scenario: Too many requests
- **WHEN** more than 5 codes are requested for one email within an hour
- **THEN** the response is 429 with `Retry-After`

### Requirement: Verify a sign-in code
`POST /v1/auth/email/verify` with email, code and device info SHALL sign the user in when the code matches and is unexpired; the user is created only when the code was requested for sign-up (see `email-sign-up-intent`). A code SHALL allow at most 5 wrong attempts and SHALL be single-use.

#### Scenario: Correct code, new email
- **WHEN** the code matches for an email with no user
- **THEN** a user and EMAIL identity are created and the response is 200 with tokens

#### Scenario: Wrong code
- **WHEN** the code does not match
- **THEN** the response is 401 `/problems/invalid-code` and the attempt is counted

#### Scenario: Sixth attempt
- **WHEN** 5 wrong attempts were already made
- **THEN** the response is 429 `/problems/too-many-attempts` and the code is deleted

#### Scenario: Code reused
- **WHEN** a code that already signed someone in is sent again
- **THEN** the response is 401

### Requirement: Codes are never stored or logged in clear
The service SHALL store only a keyed hash of each code and SHALL NOT log codes under the `prod` profile.

#### Scenario: Stored code
- **WHEN** the `otp_codes` document is inspected
- **THEN** it holds a hash, not the code
