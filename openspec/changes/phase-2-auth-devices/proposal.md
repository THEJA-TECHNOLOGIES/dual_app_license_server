# Proposal

## Why

Phase 1 left every route refused. The design makes sign-in mandatory for every user (Free included): after onboarding and permissions the app shows the sign-in screen, and a signed-in user goes straight to the accounts list. Nothing else (licenses, account sync, billing) can be built until the server knows who the user is and which device they are on. This is phase 2 of `docs/design.md`.

## What Changes

- Passwordless sign-in: emailed 6-digit code, Sign in with Google, Sign in with Apple. A user is created only by an explicit sign-up (`SIGN_UP` intent, added by `email-sign-up-intent` and `social-sign-up-intent`); signing in never creates one.
- Device registration in the same call as sign-in, with a per-plan device limit (Free 1, Plus 2, Pro 3 for now, from configuration).
- Session tokens: ES256 access token (15 min) + opaque rotating refresh token (60 days, stored as SHA-256 hash, one family per device, reuse revokes the family).
- Security: replace the phase-1 deny-all rule with JWT resource-server authentication; `/v1/auth/**` public, everything else needs a valid access token for a non-revoked device.
- Endpoints: `/v1/auth/email/start`, `/v1/auth/email/verify`, `/v1/auth/oauth/google`, `/v1/auth/oauth/apple`, `/v1/auth/complete` (finish sign-in after removing a device at the limit), `/v1/auth/refresh`, `/v1/auth/logout`, `GET /v1/me`, `GET /v1/devices`, `DELETE /v1/devices/{id}`.
- MongoDB collections `users`, `identities`, `devices`, `refresh_tokens`, `otp_codes`, `rate_limits` and a small versioned migration runner that creates their indexes (TTL included).
- Rate limits on code sends, code checks and sign-ins, stored in MongoDB with TTL (no Redis).

## Capabilities

### New Capabilities
- `db-migrations`: versioned, ordered, run-once startup changes (indexes) recorded in a `migrations` collection.
- `auth-email-code`: request and verify an emailed one-time code.
- `auth-social`: verify Google and Apple ID tokens and link them to a user.
- `session-tokens`: issue, validate, rotate and revoke access and refresh tokens.
- `devices`: register, list and remove devices; enforce the device limit.
- `rate-limiting`: fixed-window counters per key for abuse-prone endpoints.

### Modified Capabilities
- `api-security` (from phase 1): deny-all becomes JWT authentication with public `/v1/auth/**`.

## Impact

- Code: new packages `auth`, `device`, `user`, `common/migration`, `common/ratelimit`, `common/security` (token service, key loading).
- Config: `app.jwt.signing-key` (a private EC P-256 JWK as JSON, which also carries the `kid`) becomes required under `prod`; new `app.auth.google.client-ids`, `app.auth.apple.audiences`; `app.plans.<code>.max-devices`.
- No new Maven dependencies: Nimbus JOSE comes with the OAuth2 resource-server starter.
- Out of scope: real email delivery provider (an `EmailSender` interface with a log-only dev implementation ships now; provider chosen later), licenses and JWKS endpoint (phase 3), account sync (phase 4), Play Integrity / App Attest (later), account deletion (phase 6).
