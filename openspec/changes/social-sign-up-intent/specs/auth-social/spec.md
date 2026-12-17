# Spec Delta

## MODIFIED Requirements

### Requirement: Sign in with Google
`POST /v1/auth/oauth/google` with a Google ID token, device info and an intent (`SIGN_IN` or `SIGN_UP`) SHALL verify the token's signature, issuer, audience, expiry and `email_verified`. With `SIGN_IN` it SHALL sign in the matching user (identity, else verified email, linking the identity); with `SIGN_UP` it SHALL create the user and identity and sign in. It SHALL NOT create a user for `SIGN_IN`.

#### Scenario: Valid token
- **WHEN** a valid Google ID token is posted with `SIGN_IN` for an existing user
- **THEN** the response is 200 with tokens

#### Scenario: Wrong audience
- **WHEN** the token's audience is not a configured client id
- **THEN** the response is 401 `/problems/invalid-id-token`

#### Scenario: Sign-up creates the account
- **WHEN** a valid Google ID token for an unknown user is posted with `SIGN_UP`
- **THEN** a user and GOOGLE identity are created and the response is 200 with tokens

### Requirement: Sign in with Apple
`POST /v1/auth/oauth/apple` with an Apple identity token, device info and an intent SHALL verify signature, issuer, audience and expiry; the Apple `sub` identifies the user even when no email is present. Intents behave as for Google, except that creating a user requires a verified email.

#### Scenario: Returning Apple user without email
- **WHEN** a valid token without an email claim is posted with `SIGN_IN` for a known Apple `sub`
- **THEN** the user linked to that `sub` is signed in

#### Scenario: First Apple sign-up without email
- **WHEN** a valid token without a verified email is posted with `SIGN_UP` for an unknown `sub`
- **THEN** the response is 422 `/problems/email-required` and no user is created

## ADDED Requirements

### Requirement: Social sign-in without an account
A social `SIGN_IN` with no matching user SHALL return 404 `/problems/account-not-found` and write no user or identity. When the ID token carried a verified email the response SHALL include a `signUpToken`, valid once for 10 minutes and stored only as a SHA-256 hash with the provider, subject and email.

#### Scenario: Unknown Google account
- **WHEN** a valid Google ID token for an unknown user is posted with `SIGN_IN`
- **THEN** the response is 404 `/problems/account-not-found` with a `signUpToken`, and no user exists for that email

### Requirement: Finish social sign-up with the token
`POST /v1/auth/oauth/sign-up` with a `signUpToken` and device info SHALL create the user and identity from the stored values and sign in (device limit and `pendingSignIn` as for any sign-in). An unknown, used or expired token SHALL return 401 `/problems/invalid-sign-up-token`.

#### Scenario: Token used
- **WHEN** the `signUpToken` from a 404 is posted with device info
- **THEN** the user is created and the response is 200 with tokens

#### Scenario: Token reused
- **WHEN** the same `signUpToken` is posted again
- **THEN** the response is 401 `/problems/invalid-sign-up-token`

### Requirement: No duplicate social sign-up
A social `SIGN_UP` for a user that already exists (by identity or verified email) SHALL return 409 `/problems/account-exists` and write nothing.

#### Scenario: Sign up twice
- **WHEN** a Google `SIGN_UP` is posted for a user who already signed up
- **THEN** the response is 409 `/problems/account-exists`
