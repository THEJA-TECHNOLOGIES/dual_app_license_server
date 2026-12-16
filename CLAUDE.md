# Dual App licensing server

Backend for Dual App: sign-in, devices, signed offline licenses, synced account list, and billing (RevenueCat + Razorpay).
Full design: `docs/design.md` (exported from the design doc; the doc wins if they differ). Read it before starting a phase.

## Stack (do not change without asking)
- Java 25, Spring Boot 4.2.x, Maven (`./mvnw`).
- Spring WebFlux only. Never add `spring-boot-starter-web` (servlet/MVC) or any blocking client.
- MongoDB through Spring Data **Reactive** MongoDB. No JPA, no JDBC, no Redis (use Mongo TTL indexes for codes and rate limits).
- Outbound HTTP only through `WebClient`. Do not add Razorpay, RevenueCat or Google SDKs that block.
- Spring Security reactive + OAuth2 Resource Server; ES256 JWTs (Nimbus JOSE) for access and license tokens, each with a `kid`.
- Tests: JUnit 5, `StepVerifier`, `WebTestClient`, Testcontainers MongoDB. Docker + GitHub Actions for CI/CD.

## Rules
- Nothing on a request path may block: no `.block()`, `Thread.sleep`, blocking I/O. Wrap unavoidable blocking work in `Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())` and say why in a comment.
- Base package `app.dual.dual_license_server`; one sub-package per area: `auth`, `device`, `accounts`, `license`, `billing`, `user`, `common`.
- API under `/v1`, JSON, errors as RFC 9457 `ProblemDetail`.
- Every user must sign in (Free included). Enforce plan limits (`max_accounts`, `max_devices`) on the server, never only in the app.
- Never store or log passwords, OTP values, refresh tokens (store SHA-256 hashes only), cookies, chats or vault data. Encrypt account identifiers (phone number/username) with AES-256-GCM before saving.
- Secrets (Mongo URI, signing key, data key, RevenueCat and Razorpay keys, webhook secrets) come from environment/secret manager. Never commit them; never put them in `application.yaml`.
- Webhooks (RevenueCat, Razorpay): verify signature on the raw body first, store the event by its provider ID (idempotent), then process.
- Plans: free = 2 accounts, plus = 4 (₹50), pro = unlimited (₹149). Plan codes `free`, `plus`, `pro` match RevenueCat entitlement IDs.

## Build phases (see docs/design.md)
1. Skeleton: Mongo config, Docker image, GitHub Actions CI, health checks.
2. Auth and devices. 3. Licenses + JWKS. 4. Account sync. 5. Billing. 6. Launch hardening.

## Commands
- Build and test: `./mvnw verify` (needs Docker running for Testcontainers).
- Run locally with a throwaway Mongo: run `TestDualLicenseServerApplication` from the test sources.
