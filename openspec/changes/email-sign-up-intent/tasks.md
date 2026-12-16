# Tasks

## 1. Implementation

- [x] 1.1 `EmailIntent` enum; `intent` on `OtpCode` (missing reads as `SIGN_IN`); `EmailStartRequest` gets required `intent`
- [x] 1.2 `EmailCodeService.start`: rate limits, then user lookup, then 404 `/problems/account-not-found` / 409 `/problems/account-exists`, else store code with intent and send
- [x] 1.3 `EmailCodeService.verify` returns email and stored intent; `AuthService.completeSignIn(..., mayCreate)` creates only for `SIGN_UP` (Google/Apple unchanged)

## 2. Docs

- [x] 2.1 OpenAPI annotations on `email/start` and `email/verify` (new statuses and problem types, intent schema); regenerate `docs/openapi.yaml`
- [x] 2.2 `docs/design.md`: email start takes an intent; new problem types

## 3. Checks

- [x] 3.1 Tests: sign-in with no account (404, no code), sign-up with existing account (409, no code), sign-in existing (202 + sign-in), sign-up new (202 + user created), sign-in code never creates, intent stored, limits before lookup, missing intent 400
- [x] 3.2 `./mvnw verify` green
