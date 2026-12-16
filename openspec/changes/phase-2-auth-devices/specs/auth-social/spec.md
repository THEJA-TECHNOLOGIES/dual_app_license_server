# Spec Delta

## ADDED Requirements

### Requirement: Sign in with Google
`POST /v1/auth/oauth/google` with a Google ID token and device info SHALL sign the user in when the token's signature, issuer, audience, expiry and `email_verified` are valid.

#### Scenario: Valid token
- **WHEN** a valid Google ID token is posted
- **THEN** the response is 200 with tokens

#### Scenario: Wrong audience
- **WHEN** the token's audience is not a configured client id
- **THEN** the response is 401 `/problems/invalid-id-token`

### Requirement: Sign in with Apple
`POST /v1/auth/oauth/apple` with an Apple identity token and device info SHALL sign the user in when signature, issuer, audience and expiry are valid; the Apple `sub` identifies the user even when no email is present.

#### Scenario: Returning Apple user without email
- **WHEN** a valid token without an email claim is posted for a known Apple `sub`
- **THEN** the user linked to that `sub` is signed in

### Requirement: Account linking by verified email
When a social sign-in has a verified email that matches an existing user with no identity for that provider, the service SHALL link the new identity to that user instead of creating a second user.

#### Scenario: Email user then Google
- **WHEN** a user who signed in by email code signs in with Google using the same verified email
- **THEN** both identities belong to one user
