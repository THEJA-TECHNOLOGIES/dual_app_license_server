# Tasks

## 1. Display name

- [x] 1.1 `User.displayName`; `UserService.requireDisplayName`; `create(identity, displayName)`
- [x] 1.2 Email sign-up: `EmailVerifyRequest.displayName`, checked before the code is used for `SIGN_UP`
- [x] 1.3 Social sign-up: `displayName` on `IdTokenRequest` and `SocialSignUpRequest`; Google `name` claim in `SignInIdentity` and `SignUpToken`
- [x] 1.4 `displayName` in `MeResponse` and `SignInUserResponse`; tests

## 2. Edit my name

- [x] 2.1 `PATCH /v1/me` (`UpdateMeRequest`, `UserService.updateDisplayName`, OpenAPI); CORS allows `PATCH`; tests

## 3. Edition

- [x] 3.1 `User.Edition`, `PERSONAL` at sign-up; `edition` in `MeResponse`; `ed` access-token claim; tests

## 4. Device OS version

- [x] 4.1 `osVersion` on `DeviceInfo`, `Device`, `seenAgain`, `DeviceResponse`; tests

## 5. Daily activity

- [x] 5.1 `UserActivityDay` document and indexes; upsert on sign-in and refresh, fire-and-forget; tests

## 6. Docs and checks

- [x] 6.1 docs/design.md, CLAUDE.md, `docs/openapi.yaml`
- [x] 6.2 Full `./mvnw verify` green
