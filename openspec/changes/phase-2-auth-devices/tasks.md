# Tasks

## 0. Prep

- [x] 0.1 Archive `phase-1-skeleton` so its specs land in `openspec/specs/` (needed for the MODIFIED `api-security` delta); verify `openspec/specs/api-security/spec.md` exists
- [x] 0.2 (carried from phase-1-skeleton 1.4) `MongoConfig` transaction manager: verify `./mvnw verify` passes (`contextLoads`) — needs Docker
- [x] 0.3 (carried from phase-1-skeleton 1.5) Testcontainers pinned to `mongo:8.0`: verify `./mvnw verify` passes — needs Docker
- [x] 0.4 (carried from phase-1-skeleton 4.1) Verify `./mvnw -B package && docker build -t dual-license-server .` succeeds and `docker run -e SPRING_MONGODB_URI=<uri> -p 8081:8081 dual-license-server` answers liveness with `UP` — needs Docker
- [x] 0.5 (carried from phase-1-skeleton 4.2) Verify the image carries no secrets: `docker history --no-trunc` and `docker inspect` show no secret values or secret-bearing env vars — needs Docker
- [ ] 0.6 (carried from phase-1-skeleton 6.1) Run `./mvnw verify` from clean and confirm every phase-1 scenario in `openspec/specs/` (api-security, ci-pipeline, runtime-configuration, service-health) was covered by a verification — local checks all pass; still open: the ci-pipeline run scenarios (push to `dev` runs the workflow, secrets reach the build) need a real GitHub Actions run

## 1. Foundations

- [x] 1.1 `common/Ids` (UUIDv7 string ids, no new dependency); verify with a unit test that ids sort by creation time
- [x] 1.2 `common/migration`: `Migration` interface, `MigrationRunner` (ordered, recorded in `migrations`, fails startup on error, readiness only after success); verify with Testcontainers that a second start runs nothing
- [x] 1.3 Migration `0001-auth-indexes`: all indexes in design.md incl. TTL on `refresh_tokens.expiresAt`, `otp_codes.expiresAt`, `rate_limits.expiresAt`; verify via `listIndexes`
- [x] 1.4 `common/ratelimit/RateLimiter` (Mongo upsert counter, 429 + `Retry-After`); verify limit+1 call fails
- [x] 1.5 Config records: `JwtProperties` (signing-key, issuer; key-id later dropped, the `kid` comes from the JWK), `AuthProperties` (code-pepper, google client-ids, apple audiences), `PlanProperties` (max-devices per plan); add the new prod-required settings to `RequiredProductionSettings`; verify prod start without them fails naming them

## 2. Users, identities, devices

- [x] 2.1 Documents + reactive repositories for `users`, `identities`, `devices`, `refresh_tokens`, `otp_codes`
- [x] 2.2 `DeviceService.registerOrReuse` with plan limit and 409 `/problems/device-limit` listing active devices; verify Free user's second install is refused

## 3. Tokens and security

- [x] 3.1 `SigningKeyLoader` (EC P-256 JWK JSON via Nimbus `ECKey.parse`, `kid` from the JWK; ephemeral key + WARN outside prod; test-scope `TestSigningKeys` generator) and `TokenService` (ES256 access token with `kid`, `sub`, `did`, `plan`; refresh token create/rotate/revoke with family reuse detection); verify with StepVerifier incl. reuse case
- [x] 3.2 Replace phase-1 `SecurityConfig`: `/v1/auth/**` public, health as before, rest JWT resource server with ES256 public-key decoder + issuer validator + revoked-device check; keep problem-details handlers; verify `/v1/me` 401 without token, 200 with token, 401 after device removal

## 4. Sign-in methods

- [x] 4.1 `EmailSender` interface + `LoggingEmailSender` (non-prod only); prod startup fails without a real sender
- [x] 4.2 `EmailCodeService` start/verify (HMAC with pepper, 10-min TTL, 5 attempts, single use, rate limits); verify all auth-email-code scenarios with WebTestClient
- [x] 4.3 `SocialTokenVerifier` for Google and Apple (`NimbusReactiveJwtDecoder.withJwkSetUri`, issuer/audience/expiry, Google `email_verified`), decoders as replaceable beans; verify with test-generated keys
- [x] 4.4 `AuthService.completeSignIn` (find/create/link user in a transaction → register device → issue tokens); verify linking by verified email
- [x] 4.5 Pending sign-in at the device limit: migration `0002-pending-sign-ins` (TTL index); on `DeviceLimitException` add a 5-min single-use `pendingSignIn` (stored as SHA-256) to the 409; `AuthService.completeAfterRemoval(pendingSignIn, removeDeviceId)` revokes that device and its refresh tokens, registers the new device and issues tokens; verify the three "Finish sign-in by removing a device" scenarios

## 5. Endpoints

- [x] 5.1 `AuthController`: email/start, email/verify, oauth/google, oauth/apple, complete (already added in section 4 to verify its scenarios over HTTP), refresh (403 `/problems/account-disabled` for a disabled user, per the session-tokens "Refresh by a disabled user" scenario), logout, with Bean Validation on request records
- [x] 5.2 `MeController` `GET /v1/me`; `DeviceController` `GET /v1/devices`, `DELETE /v1/devices/{id}`
- [x] 5.3 Problem `type` URIs as listed in design.md; verify no response or log contains a code or token

## 6. Wrap-up

- [x] 6.1 Update `CLAUDE.md` secrets table with `APP_JWT_SIGNING_KEY` (JWK JSON), `APP_AUTH_CODE_PEPPER`, `APP_AUTH_GOOGLE_CLIENT_IDS`, `APP_AUTH_APPLE_AUDIENCES`, and the command that generates a signing JWK with `TestSigningKeys`; verify the documented command prints a key that `SigningKeyLoader` accepts
- [x] 6.2 `./mvnw verify` green; every scenario in `specs/` covered by a test

## Follow-ups for phase 6 (not tracked in this change)

- Device-limit race: keep a conditional active-device counter on the user (increment only while below the plan limit, decrement on removal) so two installs signing in at once cannot both pass the count.
