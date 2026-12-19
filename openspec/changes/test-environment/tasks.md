# Tasks

## 1. Deployed-server checks for prod and test

- [x] 1.1 `RequiredProductionSettings`: run the required-settings check for `prod` and `test`, keep the dev-tools refusal `prod`-only; verify with new cases in `RequiredProductionSettingsTests` (missing setting under `test` fails, dev tools under `test` allowed, under `prod` refused)
- [x] 1.2 `SigningKeyLoader`, `EmailCodeService` (pepper) and `LoggingEmailSender`: treat `test` like `prod`; verify the existing tests still pass

## 2. Profile files

- [x] 2.1 Add `application-test.yaml` (Swagger on, test site URL, email links, CORS origins, admin domain, `cookie-secure: true`); verify a test starting with profile `test` gets 200 on `/v3/api-docs`
- [x] 2.2 `application-prod.yaml`: production site URL, email links, CORS origins, admin domain, `cookie-secure: true` (Swagger stays off); verify `OpenApiDisabledTests` and the full suite pass

## 3. Docs

- [x] 3.1 `CLAUDE.md` env table: add "needed under local / test / prod" and mark which values the profile files already supply; `docs/design.md` gets the three environments; verify the table matches `RequiredProductionSettings`
