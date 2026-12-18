# Design

## Context

Theja Admin is a separate audience on the same server. It reuses the ES256 key, `DataCipher`, `Hashes`, `RateLimiter`, `AuditEvent`, the Google ID-token decoders and the device revoke paths.

## Decisions

- **Two security filter chains.** An `@Order(HIGHEST_PRECEDENCE)` chain matches `/admin/v1/**` with its own decoder (`aud` contains `admin`, staff ACTIVE, session live); the existing chain keeps `/v1/**` and now requires `aud` `app`. A user token on `/admin/v1` and an admin token on `/v1` are both 401.
- **Admin Google decoder** is a third member of `IdTokenDecoders` (audiences `app.admin.google-client-ids`), so tests replace all three with one bean. `SocialTokenVerifier.decodeAdminGoogle` returns the verified JWT; the admin service checks `hd`, the email domain and `email_verified`.
- **Pending sign-ins** (`staff_pending_sign_ins`): token hashed, 5 minutes (TTL), attempts counted atomically; deleted on success or on the 5th wrong code.
- **TOTP**: RFC 6238 (HMAC-SHA1, 6 digits, 30 s, ±1 step) with `javax.crypto`; secret 20 random bytes, Base32, stored with `DataCipher`. One replay guard, `Staff.totpLastStep`, shared by sign-in and step-up: a code is good once, whatever it was used for.
- **Sessions**: refresh token value never stored (SHA-256); rotation replaces the hash; revoked, expired (8 h) or idle (30 min) is 401 `/problems/admin-session-expired`. The access token carries `sid`; the decoder checks the session is not revoked, so logout and staff disable take effect at once.
- **Roles** are read from the `staff` document on each request (not trusted from the token), so a role change applies at once.
- **Reasons** are a validated body field on every admin write DTO (`@Size(min = 5, max = 500)`), giving the usual 400 field error.
- **Audit**: `AuditEvent` gains `actorType` and `scope`; missing values mean USER and BUSINESS. Staff events are written by `StaffAuditService`; the Business console query adds `scope != THEJA`.
- **Masking**: phone numbers (starting `+`) keep the country code (from a small known list, else the first 2 digits) and the last 3 digits; other identifiers keep the first 2 characters.
- **IP allow-list**: a `WebFilter` ordered before Spring Security with a small CIDR matcher on the resolved client address (Spring's `IpAddressMatcher` drags in servlet types); only IP literals reach `InetAddress`, so it never does a DNS lookup.
- **Self-change** is 409 `/problems/self-change-not-allowed`; the last-Owner check runs first, so the only Owner demoting themself gets `/problems/last-owner`.
- **Search and list queries** use `ReactiveMongoTemplate` in the admin package, so no other area's repository changes.

## Risks

- User tokens issued before this change have no `aud` and stop working (not launched, acceptable).
