# Design

## Context

Phase 2 code works and is tested (98 tests). This change keeps every response status and body except where listed, and uses the existing tests plus `docs/openapi.yaml` as the contract.

## Goals / Non-Goals

**Goals:** layering (controller -> service -> repository), one error path, mapped DTOs, event-driven emails, declarative indexes, configurable security paths and CORS.

**Non-Goals:** new endpoints or plans (step 10 is the separate change `social-sign-up-intent`), a real email provider, changing token formats.

## Decisions

- **Layering.** Controllers inject services only and call one method per endpoint. `AuthService` (sign-in flows), `SessionService` (device registration, tokens, `/complete`, refresh, logout), `UserService` (lookup, linking, creation, `/v1/me`), `DeviceService` (devices, `/v1/devices`). The client IP reaches services through a `@ClientAddress String` parameter filled by a `HandlerMethodArgumentResolver` (hidden from OpenAPI), so controllers need no helper bean.
- **DTOs.** Records under `<feature>/dto/request|response`; response records keep their OpenAPI schema names (`SignInResult`, `SignInUser`, `SignInDevice`, `Device`, `Me`, `DeviceSummary`) so the document does not churn. `DeviceInfo` stays in `device` because it is also stored inside `pending_sign_ins`.
- **MapStruct** 1.6.3, `defaultComponentModel=spring`, processor order lombok, lombok-mapstruct-binding 0.2.0, mapstruct-processor (also for tests' compile). Internal `SignInResult(User, Device, AccessToken, IssuedRefreshToken)` is mapped by `AuthMapper` (using `UserMapper`, `DeviceMapper`).
- **Lombok.** `@RequiredArgsConstructor` wherever a constructor only assigns fields; constructors with logic stay hand-written (`EmailCodeService` derives the pepper, `TokenService` builds the signer). `lombok.config` copies `@Value` to generated constructor parameters. `@With` replaces `User.withLastSignInAt/withEmail`, `Device.seenAt/revoked`; `@Builder` on `User`, `Device`, `RefreshToken`.
- **Errors.** `ErrorCode` enum holds status, type, title and default detail for every problem type (plus generic `BAD_REQUEST`, `UNAUTHORIZED`, `FORBIDDEN`, `INTERNAL_ERROR` with `about:blank`). `ApiException(ErrorCode)` carries an optional detail override, extra properties (`maxDevices`, `devices`, `pendingSignIn`, later `signUpToken`) and headers (`Retry-After`). `GlobalExceptionHandler extends ResponseEntityExceptionHandler` (WebFlux) maps it to `ProblemDetail`, adds `errors: [{field, message}]` to `WebExchangeBindException` 400s, and turns anything unhandled into a 500 with a fixed detail (logged with stack trace, never echoed). `spring.webflux.problemdetails.enabled` is set to false because this handler replaces Boot's. Security refusals still go through `ProblemResponses`, now fed from `ErrorCode.UNAUTHORIZED/FORBIDDEN`.
- **Events.** `SignInCodeRequestedEvent` (EmailCodeService), `UserSignedUpEvent` (UserService, inside the sign-up transaction, published with Spring's `TransactionalEventPublisher`), `DeviceAddedEvent` (DeviceService, new device only). `notification.EmailNotificationListener` uses `@TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)`: events from a transaction run after commit and are dropped on rollback; events outside one run at once. The listener subscribes to the `EmailSender` `Mono` and returns (fire-and-forget, errors logged), so sending never blocks or fails the request. `EmailSender` gains `sendWelcome` and `sendNewDeviceAlert`; `LoggingEmailSender` moves to `notification` and stays dev-only. Event `toString`s never include the code.
- **Indexes.** `@Indexed`/`@CompoundIndex` on records with the same names and options the migrations used (`email_unique_when_present` partial on `{email: {$type: 2}}`, TTL `expiresAt_ttl` with `expireAfter = "0s"`, ...), so a database created by the old migrations is already compliant. Rate-limit counters get a `RateLimitCounter` document so their TTL index is declared too. `auto-index-creation: true`. The `migrations` collection is no longer used.
- **Security paths.** `SecurityProperties` (`app.security.public-paths`, `authenticated-paths` as method + pattern, `docs-paths`) bound from `application.yaml`; order: health, docs (if springdoc enabled), authenticated paths, public paths, everything else authenticated.
- **CORS.** `CorsProperties` (`app.cors.allowed-origins|allowed-methods|allowed-headers|allow-credentials|max-age`) -> `CorsConfigurationSource` for `/**`; security chain `.cors(withDefaults())`. Dev default `http://localhost:3000`; `application-prod.yaml` clears the origins, so production allows none unless `APP_CORS_ALLOWED_ORIGINS` is set.
- **Plans.** `max-devices: -1` means unlimited; `PlanProperties.isUnlimited`, and `DeviceService` skips the count.

## Risks / Trade-offs

- Fire-and-forget sign-in-code email: a provider failure no longer fails `POST /email/start` (the client gets 202, the error is logged). Acceptable; the user can request another code.
- Index creation at startup is asynchronous; a request in the first instant after boot could run before an index exists. Acceptable before launch; versioned migrations return once there is live data (noted in CLAUDE.md).
- A first-device alert is sent on every new device, including the first one after sign-up.

## Follow-up decisions

- The sign-in code email is not an event: `/email/start` exists to deliver it, so it is awaited in the request and a sender failure is 503 `/problems/email-unavailable` (the stored code is deleted). Welcome and new-device emails stay after-commit, fire-and-forget events.
- `GlobalExceptionHandler` handles Spring Security's `AccessDeniedException` and `AuthenticationException` (403/401 with `ErrorCode.FORBIDDEN`/`UNAUTHORIZED`), so method security added later is not turned into a 500 by the catch-all.
- Startup index creation can race a first transaction (`WriteConflict ... catalog changes`, labelled `TransientTransactionError`). The `TransactionalOperator` bean in `MongoConfig` retries any transaction failing with that label, up to 3 attempts (backoff 50 ms, then 100 ms), each attempt a new transaction; other errors are not retried.
