# Design

## Context

Additive; follows CLAUDE.md change discipline. Reuses `SigningKeys`, `JwtProperties`, `PlanProperties`, `UserService`, `RateLimiter`, `ErrorCode` and MapStruct mappers.

## Decisions

- **Limits:** `PlanProperties.Plan` gains `maxLinkedAccounts, desktop, sync, loginSync`; `limits(planCode)` returns the `Plan` (free fallback) and `maxDevices` uses it. The API/claim shape `{linkedAccounts, devices, desktop, sync, loginSync}` is `LimitsResponse`, mapped from `Plan` by `LicenseMapper`; `UserMapper` reuses it for `/v1/me`.
- **Signing:** `LicenseService` builds an `ECDSASigner` from the same `SigningKeys` bean (no second key load) and puts its `kid` in the header; `typ` is `license+jwt`, `iss` is `app.jwt.issuer`. `iat` is truncated to seconds so `exp`/`grace` in the token equal `expiresAt`/`graceUntil` in the response. `lim` is a JSON object; `ed` is omitted for old records without an edition.
- **Not an access token:** the access-token decoder adds `JwtTypeValidator.jwt()` (accepts `typ: JWT`, which access tokens use), so a license is refused with 401.
- **Endpoint:** `POST /v1/licenses` takes `sub`/`did` from the access token, reads the user (plan, edition) via `UserService`, checks the rate limit `license-device:<deviceId>` 60/h (`SignInBudget.LICENSE`), signs, saves the `License`, returns `LicenseResponse`. Disabled users and removed devices never reach it (access-token check).
- **JWKS:** `LicenseService.jwks()` returns `{"keys": [SigningKeys.publicJwk()]}` (Nimbus public JWK, so no `d`); the controller adds `Cache-Control: public, max-age=3600`. Path added to `app.security.public-paths`.
- **Package:** `license` (singular), as CLAUDE.md and design.md name it.

## Risks / Trade-offs

- Rotating the signing key changes the JWKS immediately; publishing the previous key during rotation is left for key rotation work.
- License records are audit only; revocation is not enforced (the app checks offline).
