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

## Secrets and running the image
Each secret lives in GitHub secrets (environment `production`). The Maven build gets the ones it needs as `-D<spring.property>` in `.github/workflows/ci.yml` (passed through step `env` and quoted `"$VAR"`); the container gets all of them as env vars at `docker run`. Add new secrets as one more row here (and in the workflow if the build needs them).

| GitHub secret | Build (`-D`) | Runtime env var | Value |
| --- | --- | --- | --- |
| `MONGODB_URI` | `-Dspring.mongodb.uri` | `SPRING_MONGODB_URI` | MongoDB connection string |
| `JWT_SIGNING_KEY` | `-Dapp.jwt.signing-key` | `APP_JWT_SIGNING_KEY` | Private EC P-256 JWK as one line of JSON; its `kid` goes in every token |
| `AUTH_CODE_PEPPER` | not needed | `APP_AUTH_CODE_PEPPER` | Random secret for hashing sign-in codes (e.g. `openssl rand -base64 32`) |
| `AUTH_GOOGLE_CLIENT_IDS` | not needed | `APP_AUTH_GOOGLE_CLIENT_IDS` | Comma-separated Google OAuth client ids |
| `AUTH_APPLE_AUDIENCES` | not needed | `APP_AUTH_APPLE_AUDIENCES` | Comma-separated Apple audiences (bundle id, service id) |

Generate a signing key (prints one line of JSON; pick a new `kid` per key, e.g. by date):
```
java -cp ~/.m2/repository/com/nimbusds/nimbus-jose-jwt/10.9.1/nimbus-jose-jwt-10.9.1.jar \
  src/test/java/app/dual/dual_license_server/common/security/TestSigningKeys.java 2026-12-k1
```

```
docker run --env-file /etc/dual-license/app.env -p 8080:8080 -p 127.0.0.1:8081:8081 dual-license-server
```
- Put the runtime variables (plus `SPRING_PROFILES_ACTIVE=prod`) in the env file, one `NAME=value` per line, no quotes; JSON values work as-is.
- Port 8080 is the API; 8081 is Actuator health (`/actuator/health/liveness`, `/readiness`) and must stay internal.
- With profile `prod`, startup fails naming any missing runtime variable above, and also until a real `EmailSender` bean exists (the logging one is dev-only).
- MongoDB must be a replica set (sign-in uses transactions). Atlas always is; a local single node needs `--replSet rs0` and `rs.initiate()`.
- The Docker image is built only in GitHub Actions (on push to `dev`) from the CI jar.
