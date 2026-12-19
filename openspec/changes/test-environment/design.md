# Design

## Context

Profile checks today are hard-coded to `prod` in four places: `RequiredProductionSettings`, `SigningKeyLoader`, `EmailCodeService` (pepper) and `LoggingEmailSender` (`@Profile("!prod")`). Spring's order is: command line > `-D` > env vars > `application-<profile>.yaml` > `application.yaml`.

## Goals / Non-Goals

**Goals:** one place that says "this is a deployed server" (prod or test); profile files hold every non-secret value that differs between test and prod.

**Non-Goals:** no new local profile (local stays "no profile"); no change to how the image is built or deployed; secrets never go in any yaml.

## Decisions

- **Profile name `test`.** Matches the branch, the hostnames and the workflow. No test class activates a `test` profile today, so nothing collides. Alternative `staging` was rejected to keep one name everywhere.
- **Deployed = `prod | test`.** The four checks use `Profiles.of("prod | test")`; only the dev-tools refusal and the Swagger switch stay `prod`-only. Alternative: a separate property such as `app.deployed=true` (rejected: one more setting to forget).
- **Required list unchanged and shared.** Both profiles need the same secrets and settings; `APP_MAIL_SITE_URL` and `APP_ADMIN_ALLOWED_DOMAIN` stay on the list but are now satisfied by the profile files.
- **Values in profile files, overridable by env.** Hostnames and origins are not secrets, so committing them removes env-file drift between servers.
- **`cookie-secure`**: `false` in `application.yaml` (local http), `true` in both profile files.

## Risks / Trade-offs

- [A server started without a profile behaves like local: random keys, no checks] → document `SPRING_PROFILES_ACTIVE` as the first line of each env file.
- [Committed prod origins could be stale] → env var still overrides; change via a normal commit.

## Migration Plan

Test server env file: add `SPRING_PROFILES_ACTIVE=test`; drop the now-redundant non-secret lines. Production: no change needed (env values still win). Rollback: revert the commit; env files keep working.
