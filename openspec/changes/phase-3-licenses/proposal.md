# Proposal

## Why

Dual App unlocks features from a signed license it checks offline on every launch (signature with our public key, `did` equals its install's device, `exp` and `grace` for time). Phase 3 makes the server issue that license and publish the public key, with plan limits read from configuration (a `plans` collection comes later with Theja Admin).

## What Changes

- `app.plans.<code>` gains `max-linked-accounts`, `desktop`, `sync`, `login-sync` next to `max-devices` (-1 = unlimited); `PlanProperties.limits(planCode)` returns them, unknown codes fall back to `free`.
- New `license` package: `LicenseService` signs an ES256 license JWT (header `typ: license+jwt`, same key and `kid` as access tokens) with `iss sub did ed plan lim iat exp grace jti`. Durations `app.license.valid-for` (7d) and `app.license.grace` (14d).
- The access-token decoder rejects `typ: license+jwt`.
- Every license is saved to `licenses` (index on `userId`, TTL 90 days after `expiresAt`), audit only.
- `POST /v1/licenses` (access token, no body) returns `{license, plan, limits, expiresAt, graceUntil, serverTime}` for the caller's user and device, using the plan and edition from the database; 60 per hour per device.
- `GET /.well-known/jwks.json` (public, cached 1 hour) returns the public signing key.
- `GET /v1/me` returns `limits`.

## Capabilities

### New Capabilities
- `plan-limits`: per-plan limits from configuration.
- `licenses`: issuing, signing and recording license tokens; keeping them out of API authentication.
- `jwks`: publishing the public signing key.

### Modified Capabilities
- `user-profile`: `/v1/me` adds `limits` (added requirement).

## Impact

- Code: `common/PlanProperties`, `common/security/SecurityConfig`, `auth/SignInBudget` (license budget next to the others, made public), `user` (MeResponse, UserMapper, UserService), new `license` package.
- Config: `application.yaml` plan limits, `app.license`, JWKS public path.
- API: `POST /v1/licenses`, `GET /.well-known/jwks.json`, `limits` on `/v1/me`; `docs/openapi.yaml` regenerated.
- Replaces the design's separate activate/refresh endpoints with one `POST /v1/licenses`.
