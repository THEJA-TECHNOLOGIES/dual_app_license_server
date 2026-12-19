# Proposal

## Why

The server runs in three places: local, the test server (test-dualapp.theja.in) and production (dualapp.theja.in). Only `prod` exists as a profile, so the test server either runs as `prod` (no Swagger, no dev tools) or with no profile (random keys, the logging email sender, no startup checks). Per-environment values are also spread across env files, `application.yaml` and `application-prod.yaml` with no clear owner.

## What Changes

- Add a `test` profile (`application-test.yaml`), selected with `SPRING_PROFILES_ACTIVE=test`.
- `test` and `prod` share the deployed-server rules: startup fails naming any missing required setting (same list as today), signing key, data key and code pepper are never random, and the logging email sender is never used (real SMTP only).
- Differences:
  - Swagger UI and `/v3/api-docs`: on under `test`, off under `prod` (unchanged).
  - `app.dev-tools.enabled`: may be true under `test`; still fails startup under `prod`.
- Non-secret per-environment values move into the profile files, so the env file only carries secrets and the few settings without a fixed value: site URL, email links, CORS origins, `app.admin.allowed-domain`, `app.admin.cookie-secure: true`. An env var still overrides any of them.
- **BREAKING (config only):** `application-prod.yaml` gets the production site URL and CORS origins instead of blanks, so `APP_MAIL_SITE_URL` and `APP_CORS_ALLOWED_ORIGINS` become optional overrides under `prod`.
- Local runs (no profile) are unchanged.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `runtime-configuration`: adds the `test` profile and the rules it shares with, and the ways it differs from, `prod`.

## Impact

- Config: `application.yaml` (comments only), `application-prod.yaml`, new `application-test.yaml`.
- Code: `RequiredProductionSettings`, `SigningKeyLoader`, `EmailCodeService` (pepper check), `LoggingEmailSender` (profile condition).
- Tests: `RequiredProductionSettingsTests`; a test that the `test` profile serves the API docs.
- Docs: `CLAUDE.md` env table (a "needed under" column), `docs/design.md`.
- Deploy: the test server's `docker run` env file sets `SPRING_PROFILES_ACTIVE=test` (owned by the user; documented only).
