# Design

## Context

Phase 1 shipped the skeleton: reactive MongoDB, deny-all security with problem-details errors, health on 8081, CI. This change adds identity. Product rules come from `docs/design.md` (Authentication, How the apps trust tokens and users, Data model, API endpoints) and `CLAUDE.md`. Everything stays non-blocking.

## Goals / Non-Goals

**Goals:** one sign-in flow for all platforms; tokens the server can verify locally; device-bound sessions with theft detection; abuse limits.
**Non-Goals:** licenses, JWKS publishing, account sync, billing, attestation, email provider choice.

## Decisions

### Package layout
```
auth/      AuthController, EmailCodeService, SocialTokenVerifier, AuthService (orchestrates sign-in)
device/    Device, DeviceRepository, DeviceService, DeviceController
user/      User, Identity, repositories, MeController
common/security/  SecurityConfig (replaces phase-1 one), TokenService, SigningKeyLoader, CurrentPrincipal
common/migration/ Migration, MigrationRunner
common/ratelimit/ RateLimiter
```

### Collections (all ids UUIDv7 strings, times `Instant` in UTC)
| Collection | Fields | Indexes |
| --- | --- | --- |
| users | _id, email (lower-case, absent for an Apple user who hid it), status (ACTIVE, DISABLED), planCode (default `free`), createdAt, lastSignInAt | unique email where present (partial index, migration `0003-users-email-partial-unique`; a plain unique index treats every missing email as the same null) |
| identities | _id, userId, provider (EMAIL, GOOGLE, APPLE), subject, createdAt | unique (provider, subject); userId |
| devices | _id, userId, installId, platform (ANDROID, IOS, MACOS, WINDOWS), model, appVersion, createdAt, lastSeenAt, revokedAt | unique (userId, installId), which also serves lookups by userId |
| refresh_tokens | _id, userId, deviceId, familyId, tokenHash, createdAt, expiresAt, usedAt, revokedAt | unique tokenHash; familyId; TTL on expiresAt |
| otp_codes | _id = sha256(email), codeHash, attempts, expiresAt | TTL on expiresAt |
| pending_sign_ins | _id = sha256(pendingSignIn), userId, planCode, device (DeviceInfo), expiresAt | TTL on expiresAt (migration `0002-pending-sign-ins`) |
| rate_limits | _id = key + window start, count, expiresAt | TTL on expiresAt |
| migrations | _id = migration id, appliedAt | — |

UUIDv7: generate in a small `Ids.newId()` helper (no new dependency).

### Migration runner
`Migration` beans with `id()` (e.g. `0001-auth-indexes`) and `Mono<Void> apply(ReactiveMongoTemplate)`. `MigrationRunner` is an `ApplicationRunner`-style component that runs pending migrations in id order at startup, records each in `migrations`, and fails startup on error. Mongock was not used because its Spring Boot 4 support is unconfirmed. Readiness stays DOWN until migrations finish (publish `ReadinessState.ACCEPTING_TRAFFIC` only after). Single-instance assumption for now; note it in code.

### Email code
- `start`: normalise email (trim, lower-case), check rate limits (5 per hour per email, 100 per hour per IP), generate 6 digits with `SecureRandom`, store HMAC-SHA256(code, server pepper) — pepper from `app.auth.code-pepper` — with 10-minute expiry and attempts 0 (upsert replaces any earlier code), send via `EmailSender`. Always return 202 with the same body whether the email exists or not (superseded by change `email-sign-up-intent`: start takes `SIGN_IN`/`SIGN_UP` and refuses the wrong one with 404/409).
- `verify`: max 5 attempts per code; constant-time compare; on success delete the code and continue to "complete sign-in".
- `EmailSender` interface, `Mono<Void> sendSignInCode(String email, String code)`. Ship `LoggingEmailSender` active only outside `prod` (logs a masked email and the code at DEBUG for local testing). Under `prod` with no real sender bean, startup fails.

### Google and Apple
Verify the provider ID token locally with `NimbusReactiveJwtDecoder.withJwkSetUri(...)` (keys cached by Nimbus):
- Google: JWKS `https://www.googleapis.com/oauth2/v3/certs`, issuer `accounts.google.com` or `https://accounts.google.com`, audience in `app.auth.google.client-ids`, `email_verified` true.
- Apple: JWKS `https://appleid.apple.com/auth/keys`, issuer `https://appleid.apple.com`, audience in `app.auth.apple.audiences` (iOS bundle id, web service id). Apple may hide the email (private relay) and sends it only on first sign-in, so the `sub` is the identity key; email is stored when present.
- Linking: find identity by (provider, sub) → its user. Else if a user exists with the same verified email → link a new identity to it. A user + identity is created only on explicit sign-up (`social-sign-up-intent`); a first Apple sign-up needs the email.

### Complete sign-in (shared by all three methods)
1. Find (and link) the user, or on sign-up create the user and identity (in a Mongo transaction).
2. Register device: upsert by (userId, installId); if it is new and the user's active devices >= plan limit → 409 problem with `type` `/problems/device-limit` and the list of active devices (id, platform, model, lastSeenAt) so the app can offer removal. The 409 response also carries `pendingSignIn`: 32 random bytes (base64url), valid 5 minutes, single use, stored only as its SHA-256 in `pending_sign_ins` with the user id, plan and the new device's info.
   - `POST /v1/auth/complete {pendingSignIn, removeDeviceId}` (public, rate-limited like other sign-ins): look up by hash (unexpired) → check `removeDeviceId` is an active device of that user (else 404, pending kept) → atomically delete the pending document (`findAndRemove`; if already gone → 401 `/problems/invalid-pending-sign-in`) → revoke that device and its refresh tokens → register the new device → issue tokens. Same response as a normal sign-in.
3. Issue tokens (below), update `lastSignInAt`, `lastSeenAt`.
Response: `{accessToken, accessTokenExpiresAt, refreshToken, refreshTokenExpiresAt, user: {id, email, planCode}, device: {id}}`.

### Tokens
- Access token: JWT ES256, header `kid` = the signing JWK's `kid`; claims `iss` = `app.jwt.issuer` (default `https://api.dual.app`, placeholder), `sub` userId, `did` deviceId, `plan` planCode, `iat`, `exp` = 15 min, `jti`. Signed with Nimbus `ECDSASigner` (CPU-only, no blocking I/O).
- `SigningKeyLoader` reads `app.jwt.signing-key` at startup: a private EC P-256 JWK as JSON, parsed with Nimbus `ECKey.parse`, holding the private key, public key and `kid` in one value (no separate key-id setting, no key derivation code). It must be curve P-256, have the private part `d`, and have a `kid`. Outside `prod`, if missing, generate an ephemeral key with `ECKeyGenerator(Curve.P_256)` and log a WARN. Keys are made with the test-scope `TestSigningKeys` generator (see CLAUDE.md).
- Verification uses `NimbusReactiveJwtDecoder.withJwkSource` serving the public JWK, because Spring's `withPublicKey` builder accepts only RSA keys.
- Validation: `ReactiveJwtDecoder` built with `NimbusReactiveJwtDecoder.withJwkSource(...)` + `jwsAlgorithm(ES256)`, plus issuer validator; then a reactive check that `did` is not revoked (cache-free lookup on `devices`; acceptable at this scale). Principal exposes userId, deviceId, plan.
- Refresh token: 32 random bytes, base64url; store SHA-256 hash. `refresh`: look up by hash; if `usedAt` or `revokedAt` set → revoke whole family + 401 (`/problems/token-reused`); if expired → 401; else mark used, issue new pair in same family, update device `lastSeenAt`.
- `logout`: same as `DELETE /v1/devices/{id}` on the calling device: the device is revoked with all its refresh tokens, so its slot is free and its access token fails the per-request device check at once.
- `refresh`: look up the token's owner first and refuse a disabled user (403) before rotating, so no replacement token is created and the presented token is not used up.

### Security config
`/v1/auth/**` permitAll; health as in phase 1; everything else `authenticated()` via `oauth2ResourceServer(jwt)`. Keep phase-1 problem-details entry point and access-denied handler. CORS off (mobile/desktop clients only).

### Plan limits (temporary)
`app.plans.free.max-devices=1`, `plus=2`, `pro=3` bound to a `PlanProperties` record. Phase 3 moves plans to the `plans` collection.

### Rate limiting
Separate one-hour budgets per IP, loose enough for carrier NAT (many phones share one address): code sends 100, code checks 200, Google 200, Apple 200, `/complete` 30; plus code sends 5 per email. Keys: `code-ip:`, `code-email:<sha256(email)>`, `verify-ip:`, `google-ip:`, `apple-ip:`, `complete-ip:`.
`RateLimiter.check(key, limit, window)`: `findAndModify` upsert `$inc` on `_id = key:windowStart` with TTL; over the limit → 429 problem with `Retry-After`. Client IP from `X-Forwarded-For` only when `app.trust-proxy=true`, else remote address.

### Errors
All as `ProblemDetail` with stable `type` URIs: `/problems/invalid-code`, `/problems/code-expired`, `/problems/too-many-attempts`, `/problems/rate-limited`, `/problems/invalid-id-token`, `/problems/device-limit`, `/problems/token-reused`, `/problems/invalid-refresh-token`, `/problems/invalid-pending-sign-in`, `/problems/device-not-found`, `/problems/account-disabled`. Never echo codes or tokens.

### Disabled accounts
`User.status = DISABLED` is checked after the user is resolved at sign-in (before any device change or pending sign-in), before anything is claimed or removed in `/complete`, and at refresh (403 `/problems/account-disabled`). The per-request access-token check loads the user after the device and rejects disabled users (401); that is a second lookup per request, acceptable at this scale.

### Tests
Testcontainers Mongo started with `withReplicaSet()` (the 2.x container is standalone by default, and MongoDB refuses transactions there). Every environment's MongoDB must be a replica set (Atlas always is). `WebTestClient` end-to-end for each endpoint; `StepVerifier` for services. Social verification tested with a locally generated RSA/EC key and a stub JWKS served by a `MockWebServer`-free approach: inject the `ReactiveJwtDecoder` as a bean so tests can replace it.

## Risks / Trade-offs
- [Single instance migration runner] → add a lock document before scaling out.
- [Two new installs signing in at the same instant can both pass the device-limit count] → accepted for now; phase 6 follow-up: keep a conditional active-device counter on the user and increment it only while below the limit.
- [Device check on every request hits Mongo] → fine now; add a short cache later if needed.
- [LoggingEmailSender prints codes] → only non-prod; prod startup fails without a real sender.
- [Pepper or signing key rotation] → `kid` in tokens (from the JWK); pepper rotation invalidates only in-flight codes (10 min).

## Migration Plan
No users exist yet. Add GitHub/host secrets `APP_JWT_SIGNING_KEY` (JWK JSON), `APP_AUTH_CODE_PEPPER`, `APP_AUTH_GOOGLE_CLIENT_IDS`, `APP_AUTH_APPLE_AUDIENCES` before deploying.
