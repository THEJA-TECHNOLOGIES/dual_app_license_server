# Proposal

## Why

The app needs to greet users by name and let them change it, a placeholder for a future Business edition, the device OS version for support, and a daily activity record for later analytics (active users per day, platform and app version).

## What Changes

- Users get a `displayName` (trimmed, 1–80 characters), required at every sign-up: email sign-up takes it in `/email/verify` (400 with a `displayName` field error, code not used up, when missing); Google/Apple sign-up and `/oauth/sign-up` take it from the request, else from Google's `name` claim (kept in the sign-up token), else 400.
- `PATCH /v1/me {displayName}` edits it; `/v1/me` and the sign-in response's user return it (null for old records).
- Users get `edition` (`PERSONAL`, `BUSINESS`), `PERSONAL` at every sign-up; `/v1/me` returns it and access tokens carry an `ed` claim. Nothing sets `BUSINESS`.
- Devices get an optional `osVersion` (max 32), saved at sign-in, refreshed when the install signs in again, listed in `GET /v1/devices`.
- New `user_activity_days` collection: one row per user per UTC day, inserted (never updated) on sign-in and refresh, without failing or slowing the request; TTL 400 days. No endpoints.

## Capabilities

### New Capabilities
- `user-profile`: display name (sign-up rules, editing) and edition, including the `ed` token claim.
- `user-activity`: daily activity rows recorded at sign-in and refresh.

### Modified Capabilities
- `devices`: devices store and list the OS version (added requirement).

## Impact

- Code: `user` (User, UserService, MeController, MeResponse, new UpdateMeRequest, UserActivityDay), `auth` (requests, AuthService, EmailCodeService, SocialTokenVerifier, SignUpToken, SessionService, SignInUserResponse), `device` (DeviceInfo, Device, DeviceService, DeviceResponse), `common/security/TokenService`.
- API: new optional request fields, `PATCH /v1/me`, new response fields; `docs/openapi.yaml` regenerated. CORS allows `PATCH`.
- Data: new fields on `users` and `devices`, new `user_activity_days` collection with indexes.
