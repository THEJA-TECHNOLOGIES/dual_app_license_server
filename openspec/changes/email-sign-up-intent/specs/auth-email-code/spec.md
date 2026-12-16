# Spec Delta

## MODIFIED Requirements

### Requirement: Request a sign-in code
`POST /v1/auth/email/start` with an email and an intent (`SIGN_IN` or `SIGN_UP`) SHALL first apply the rate limits, then look up the user by email. For `SIGN_IN` with no user it SHALL return 404 `/problems/account-not-found`; for `SIGN_UP` with an existing user it SHALL return 409 `/problems/account-exists`; in both cases no code is stored or sent. Otherwise it SHALL store a hashed 6-digit code valid for 10 minutes together with the intent, replace any earlier code for that email, send it by email, and return 202.

#### Scenario: Valid email
- **WHEN** a client posts a valid email with intent `SIGN_UP` and no user has that email
- **THEN** the response is 202 and one code is sent to that address

#### Scenario: Sign in, existing user
- **WHEN** a client posts intent `SIGN_IN` for an email that has a user
- **THEN** the response is 202 and one code is sent to that address

#### Scenario: Sign in, no account
- **WHEN** a client posts intent `SIGN_IN` for an email that has no user
- **THEN** the response is 404 `/problems/account-not-found` and no code is stored or sent

#### Scenario: Sign up, account exists
- **WHEN** a client posts intent `SIGN_UP` for an email that has a user
- **THEN** the response is 409 `/problems/account-exists` and no code is stored or sent

#### Scenario: Invalid email
- **WHEN** the email is malformed or the intent is missing
- **THEN** the response is 400 problem details

#### Scenario: Too many requests
- **WHEN** more than 5 codes are requested for one email within an hour, whatever the intent or outcome
- **THEN** the response is 429 with `Retry-After`, before any account lookup

### Requirement: Verify a sign-in code
`POST /v1/auth/email/verify` with email, code and device info SHALL sign the user in when the code matches and is unexpired. It SHALL create the user only when the code was requested with intent `SIGN_UP`; a code requested with `SIGN_IN` SHALL never create a user and SHALL return 404 `/problems/account-not-found` if no user has the email. A code SHALL allow at most 5 wrong attempts and SHALL be single-use.

#### Scenario: Correct code, new email
- **WHEN** the code was requested with `SIGN_UP` and matches for an email with no user
- **THEN** a user and EMAIL identity are created and the response is 200 with tokens

#### Scenario: Sign-in code never creates a user
- **WHEN** the code was requested with `SIGN_IN` and matches, but no user has the email any more
- **THEN** the response is 404 `/problems/account-not-found` and no user is created

#### Scenario: Wrong code
- **WHEN** the code does not match
- **THEN** the response is 401 `/problems/invalid-code` and the attempt is counted

#### Scenario: Sixth attempt
- **WHEN** 5 wrong attempts were already made
- **THEN** the response is 429 `/problems/too-many-attempts` and the code is deleted

#### Scenario: Code reused
- **WHEN** a code that already signed someone in is sent again
- **THEN** the response is 401
