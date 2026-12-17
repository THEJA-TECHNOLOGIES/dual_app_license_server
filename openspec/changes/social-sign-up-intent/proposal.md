# Proposal

## Why

Google and Apple sign-in still create an account silently on first use, while email sign-in already separates `SIGN_IN` and `SIGN_UP`. A user who taps "Sign in with Google" on the sign-in screen with the wrong Google account gets a new empty account. Apple can also create users with no email at all.

## What Changes

- **BREAKING** `POST /v1/auth/oauth/google` and `/oauth/apple` take a required `intent` (`SIGN_IN` | `SIGN_UP`).
- `SIGN_IN` with no matching user (no identity, no user with that verified email): 404 `/problems/account-not-found`, nothing written, plus a `signUpToken` (random, stored hashed with provider, subject and email, 10 minutes, single use) when the token carried a verified email.
- New `POST /v1/auth/oauth/sign-up` `{signUpToken, device}`: creates the user and identity, then signs in (device limit and `pendingSignIn` as today). Unknown, used or expired token: 401 `/problems/invalid-sign-up-token`. Rate-limited per IP (30/hour) like `/complete`.
- `SIGN_UP` when the user already exists (identity or verified email): 409 `/problems/account-exists`.
- Linking a new provider to an existing user by verified email stays allowed for `SIGN_IN`.
- A first sign-up without a verified email (Apple without the email scope): 422 `/problems/email-required`. No user is ever created without an email from now on.

## Capabilities

### New Capabilities
<!-- none -->

### Modified Capabilities
- `auth-social`: sign-in vs sign-up intent, sign-up token, email required for new users.

## Impact

- `AuthController`, `AuthService`, `UserService`, request DTOs, new `SignUpToken` document (`sign_up_tokens`, TTL), `ErrorCode` (3 new types), `docs/openapi.yaml`, `docs/design.md`.
- Apps must send `intent` and handle 404 (offer sign-up with `signUpToken`), 409 and 422.
- Archive after `phase-2-auth-devices` and `code-structure-cleanup`.
