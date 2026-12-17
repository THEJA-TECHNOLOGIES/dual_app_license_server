# Proposal

## Why

Review of the phase 2 code found structure problems that will multiply as phases 3-6 add endpoints: controllers that reach repositories and build responses by hand, request/response records nested in controllers, errors built ad hoc in many places, emails sent inline from auth code, hard-coded security paths, no CORS, and a migration runner for a database that has never been deployed. Plan limits also change: Plus and Pro get unlimited devices.

## What Changes

1. Controllers only call services (new `UserService`; client IP resolved by an argument resolver, not in controllers).
2. Request/response records move to `<feature>/dto/request` and `<feature>/dto/response`.
3. MapStruct 1.6.3 mappers (`UserMapper`, `DeviceMapper`, `AuthMapper`) replace hand-written entity-to-DTO mapping. New dependency, user-approved.
4. Lombok: `@RequiredArgsConstructor`, `@Slf4j`, `@With`, `@Builder` on records; documents and DTOs stay records.
5. `common/exception`: `ErrorCode`, `ApiException`, `GlobalExceptionHandler`; `ApiProblem`, `RateLimitedException`, `DeviceLimitException`, `TokenReusedException`, `InvalidRefreshTokenException` removed. Same status codes and bodies; 400 validation errors additionally list the invalid fields.
6. Emails go through application events (`SignInCodeRequestedEvent`, `UserSignedUpEvent`, `DeviceAddedEvent`) handled in a new `notification` package; events raised in a transaction are handled only after commit.
7. **BREAKING (internal)** The migration runner is removed; indexes are declared on the documents and created at startup (`auto-index-creation: true`).
8. Security path lists come from `app.security`.
9. CORS from `app.cors`.
12. **BREAKING** Plus and Pro have unlimited devices (`max-devices: -1`); Free stays at 1.

## Capabilities

### New Capabilities
- `db-indexes`: indexes declared on documents and present in every environment.
- `cors`: browser origins allowed by configuration.
- `api-errors`: one error format for every failure, including field-level validation errors and opaque 500s.
- `notifications`: emails triggered by events, after commit, off the request path.

### Modified Capabilities
- `devices`: device limit per plan (Plus and Pro unlimited).
- `db-migrations`: removed (no migration runner until the app has live data).

## Impact

- Every controller, the auth/device/user services, security config, all documents, `application.yaml`, `application-prod.yaml`, `pom.xml` (MapStruct + Lombok processors), `CLAUDE.md`, `docs/design.md`, `docs/openapi.yaml` (problem schema gains `errors`; device tag text).
- Archive after `phase-2-auth-devices` and `email-sign-up-intent` (it modifies and removes capabilities those changes add).
