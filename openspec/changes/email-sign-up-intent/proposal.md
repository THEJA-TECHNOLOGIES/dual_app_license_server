# Proposal

## Why

The app has separate "Sign in" and "Create account" screens. Today `POST /v1/auth/email/start` sends a code to any address and `/email/verify` silently creates an account for an unknown email, so a typo on the sign-in screen creates a second, empty account, and "Create account" for an existing address gives no hint that the user already has one. The server should know which the user meant and refuse the wrong one before any code is sent.

## What Changes

- **BREAKING** `POST /v1/auth/email/start` body becomes `{email, intent}` with `intent` = `SIGN_IN` or `SIGN_UP` (required).
  - `SIGN_IN` and no user with that email: 404 `/problems/account-not-found`, no code sent.
  - `SIGN_UP` and a user with that email exists: 409 `/problems/account-exists`, no code sent.
  - Otherwise 202 and the code is sent; the intent is stored with the hashed code.
- Rate limits (per IP, per email) still run first, so refused requests count too.
- `POST /v1/auth/email/verify` creates a user only when the stored intent is `SIGN_UP`; a `SIGN_IN` code never creates one (404 `/problems/account-not-found` if the user is gone). A `SIGN_IN` code for a user who exists without an EMAIL identity (e.g. signed up with Google) still links one, as before.
- Google and Apple sign-in are unchanged (find, link, or create).
- OpenAPI annotations and `docs/openapi.yaml` updated.

## Capabilities

### New Capabilities
<!-- none -->

### Modified Capabilities
- `auth-email-code`: requesting a code takes an intent and may refuse with 404/409 instead of always answering 202; verifying creates a user only for a sign-up code.

## Impact

- `AuthController` (request record, annotations), `EmailCodeService` (user lookup, intent stored on `OtpCode`), `AuthService` (no-create path), new `EmailIntent` enum.
- `otp_codes` documents gain an `intent` field; a document without one (sent before this change, at most 10 minutes old) is treated as `SIGN_IN`, which never creates a user.
- App clients must send `intent`. `docs/design.md` and `docs/openapi.yaml` updated.
- Archive after `phase-2-auth-devices` (which adds the `auth-email-code` capability this change modifies).
