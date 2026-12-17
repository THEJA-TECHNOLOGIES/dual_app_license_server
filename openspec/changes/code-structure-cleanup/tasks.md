# Tasks

## 1. Build setup

- [x] 1.1 MapStruct 1.6.3 + processor order lombok, lombok-mapstruct-binding, mapstruct-processor; `-Amapstruct.defaultComponentModel=spring`; `lombok.config`

## 2. Structure

- [x] 2.1 DTOs into `<feature>/dto/request|response` (schema names unchanged)
- [x] 2.2 Controllers call one service method; `UserService`, `SessionService`; `@ClientAddress` argument resolver
- [x] 2.3 `UserMapper`, `DeviceMapper`, `AuthMapper`; no hand-written DTO construction from entities
- [x] 2.4 Lombok on services, controllers, configs, components, records (`@With`, `@Builder`, `@Slf4j`)

## 3. Errors

- [x] 3.2 `GlobalExceptionHandler` maps `AccessDeniedException` → 403 and `AuthenticationException` → 401 with the existing `ErrorCode`s; test
- [x] 3.1 `ErrorCode`, `ApiException`, `GlobalExceptionHandler`; remove `ApiProblem` and the exception subclasses; `ProblemResponses` from `ErrorCode`; problem details auto-config off

## 4. Events

- [x] 4.1 Events + `notification` package listener after commit; `EmailSender` moved with `LoggingEmailSender`
- [x] 4.2 Sign-in code sent within `/email/start` (awaited); failure deletes the code and answers 503 `/problems/email-unavailable`; test

## 5. Persistence and config

- [x] 5.1 Remove `common/migration` and its tests; indexes on documents; `auto-index-creation: true`; index test
- [x] 5.2 `SecurityProperties` from `app.security`
- [x] 5.3 `CorsConfig` from `app.cors` (prod: none unless set)
- [x] 5.5 Retry transactions failing with `TransientTransactionError` (3 attempts, 50/100 ms) in the `TransactionalOperator` bean; test
- [x] 5.4 Plans: Plus and Pro unlimited (`-1`); tests

## 6. Docs and checks

- [x] 6.1 CLAUDE.md, docs/design.md, stale sign-up statements, `docs/openapi.yaml`
- [x] 6.2 Full `./mvnw verify` green
