# Tasks

## 1. Config and staff documents
- [x] 1.1 `AdminProperties` (`app.admin`), prod checks in `RequiredProductionSettings`, application.yaml
- [x] 1.2 `Staff`, `StaffSession`, `StaffPendingSignIn` documents and repositories

## 2. Staff sign-in
- [x] 2.1 Admin Google decoder in `IdTokenDecoders`; `SocialTokenVerifier.decodeAdminGoogle`
- [x] 2.2 `Totp` (RFC 6238); Google then TOTP sign-in with enrolment and bootstrap Owner
- [x] 2.3 Admin tokens (`aud: admin`), user tokens `aud: app`; admin security chain; refresh, logout
- [x] 2.4 Step-up, role checks, IP allow-list filter; error codes

## 3. Reasons and staff audit
- [x] 3.1 `AuditEvent.actorType`/`scope`; Business console filter; `StaffAuditService`; `GET /admin/v1/audit-events`

## 4. Search
- [x] 4.1 `GET /admin/v1/search`

## 5. Users
- [x] 5.1 List, detail, devices, linked accounts (masked), licenses, activity
- [x] 5.2 Reveal, disable, enable, sign-out-all, device remove

## 6. Staff management
- [x] 6.1 List, invite (email), change, remove

## 7. Docs and tests
- [x] 7.1 Tests written
- [x] 7.2 docs/design.md, CLAUDE.md
- [x] 7.3 Run the tests; regenerate docs/openapi.yaml (OpenApiDocTests) and the full suite
