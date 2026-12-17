# Tasks

## 1. Implementation

- [x] 1.1 `SignInIntent` (renamed from `EmailIntent`) required on `IdTokenRequest`
- [x] 1.2 `SignUpToken` document (TTL) and repository; issue on social `SIGN_IN` 404 when a verified email exists
- [x] 1.3 `POST /v1/auth/oauth/sign-up`; `SIGN_UP` 409 for existing users; `UserService.create` requires a verified email (422)
- [x] 1.4 New `ErrorCode`s: `INVALID_SIGN_UP_TOKEN`, `EMAIL_REQUIRED`; OpenAPI annotations

## 2. Checks

- [x] 2.1 Tests: SIGN_IN unknown (404 + token, nothing written), sign-up with token, token reuse, SIGN_UP existing (409), Apple first sign-up without email (422), returning Apple user without email, linking by email on SIGN_IN; existing tests send intents
- [x] 2.2 `docs/openapi.yaml` regenerated; `./mvnw verify` green
