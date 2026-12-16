# Design

## Context

The project is a fresh Spring Initializr output (Boot 4.2.0, Java 25, WebFlux, reactive MongoDB, Security, OAuth2 resource server, Actuator, Testcontainers). `application.yaml` sets only the app name. Because Spring Security is on the classpath with no configuration, Boot currently falls back to a generated password and HTTP Basic on every route. Motivation and scope: see proposal.md. Requirements: see specs/.

## Goals / Non-Goals

**Goals:**
- One place (environment or `-D` system properties) for every secret, the same in CI and at runtime.
- A container image CI can build that runs anywhere with `docker run -e ...`.
- Health probes a host or orchestrator can use without exposing them publicly.

**Non-Goals:**
- Deploying, running or pushing the image (the user owns this).
- Token authentication, JWKS, Mongo indexes or migrations (phases 2-3).
- New test suites. The existing `contextLoads` test stays as the build's smoke check.

## Decisions

### Secrets: `-D` at build, env vars at run
CI passes build-time secrets as Spring property names on the Maven command line, which Surefire forwards to the test JVM as system properties:

```
./mvnw -B package \
  -Dspring.mongodb.uri="${{ secrets.MONGODB_URI }}" \
  -Dapp.jwt.signing-key="${{ secrets.JWT_SIGNING_KEY }}"
```

At runtime the same properties arrive as environment variables through Spring's relaxed binding: `SPRING_MONGODB_URI`, `APP_JWT_SIGNING_KEY`. New secrets in later phases follow the same pair: a GitHub secret, a `-D` flag when the build needs it, and an env var at `docker run`.
- Alternative: a step-level `env:` block. Spring reads it the same way and it keeps values off the command line, but the user prefers the `-D` style. GitHub masks secret values in logs either way.
- Alternative: Maven resource filtering into `application.yaml`. Rejected: it bakes secrets into the jar.

`app.jwt.signing-key` is plumbed now but read by no code until the phase that signs tokens (it will hold the ES256 private key per CLAUDE.md). Unused properties are harmless.

### MongoDB property name
Confirmed against the Boot 4.2.0 configuration metadata: the connection is `spring.mongodb.uri` (env `SPRING_MONGODB_URI`); `spring.data.mongodb.uri` remains only as a deprecated alias. UUID format is `spring.mongodb.representation.uuid`; index creation stays under `spring.data.mongodb.auto-index-creation`.

### Fail fast in production
Under the `prod` profile an `EnvironmentPostProcessor` (`common/RequiredProductionSettings`) checks required settings before any bean is created, so a missing variable stops startup with an error naming it (`SPRING_MONGODB_URI`), instead of silently connecting to `localhost:27017`. A `${SPRING_MONGODB_URI}` placeholder in `application-prod.yaml` was rejected: Boot leaves it unresolved and the driver fails with an unhelpful connection-string error. Without the profile (local runs, tests), Boot's defaults and Testcontainers apply.

### MongoDB settings (`common/MongoConfig`)
- UUIDs stored in the standard binary format (`spring.mongodb.representation.uuid: standard`), since the design uses UUID ids.
- `auto-index-creation: false`: indexes will be managed as versioned migrations (design doc), not as annotation side effects.
- A `ReactiveMongoTransactionManager` bean, since the design assumes a replica set and later phases need multi-document transactions.

### Health on a separate management port
`management.server.port=8081`, exposure limited to `health`, details `never`, probes enabled with `readiness` including `mongo` and `liveness` only `livenessState`. The design doc marks health "internal only". A separate port keeps it off the public listener without depending on proxy rules.
- Alternative: health on 8080 with the proxy blocking `/actuator`. Simpler, but a proxy misconfiguration exposes it.

### Security baseline (`common/SecurityConfig`)
One `SecurityWebFilterChain`: permit `EndpointRequest.to(HealthEndpoint.class)`, deny every other exchange behind an entry point that returns 401 problem details. HTTP Basic, form login and CSRF are disabled (stateless JSON API). `spring.webflux.problemdetails.enabled=true`. Writing the health rule this way works whether or not the chain also applies to the management child context, which is not obvious for WebFlux, so a task verifies it. Phase 2 replaces the deny rule with JWT resource-server rules.

### Dockerfile: single stage, copy the CI jar
```
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY target/dual-license-server-*.jar app.jar
USER 10001
EXPOSE 8080 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
```
Based on the user's sample, using the JRE instead of the JDK (smaller image, no compiler in production) and a non-root user. `.dockerignore` keeps the build context to the jar. There is no `HEALTHCHECK` (the JRE image has no curl); hosts probe 8081.
- Alternative: a multi-stage build that compiles inside Docker. Rejected: Docker runs only in CI, which already built the jar.

### Workflow shape
`.github/workflows/ci.yml`: trigger `push` on `develop`, `environment: production`, `permissions: contents: read`, latest `actions/checkout` and `actions/setup-java` (Temurin 25, Maven cache), `./mvnw -B package` with the `-D` flags, then `docker build -t dual-license-server:${{ github.sha }} -t dual-license-server:latest .`. Dropped from the sample: `docker image prune` (runners start empty) and `contents: write` (nothing is pushed).

### Tests
Tests keep `@ServiceConnection` on the Testcontainers MongoDB, which overrides `spring.mongodb.uri`, so the build never writes to the real database even though the URI is passed. The image is pinned to `mongo:8.0` instead of `latest` to match the design doc and avoid surprise upgrades.

## Risks / Trade-offs

- [The production MongoDB URI is passed to the build] → Tests use `@ServiceConnection`, which takes precedence. Optionally point the `MONGODB_URI` GitHub secret at a separate CI database.
- [The image is built but goes nowhere when the runner ends] → Accepted: the user owns where it runs. A push or deploy step is added later.
- [The `-D` values appear in the runner's process list] → Acceptable on ephemeral GitHub-hosted runners; GitHub masks them in logs.
- [The `spring.mongodb.uri` name differs in Boot 4.2] → Task 1.1 verifies it before anything depends on it.
- [`develop` does not exist yet] → The workflow simply won't run until the user creates it.

## Migration Plan

No existing deployment. Rollout: merge, create `develop`, add the GitHub secrets, push. Rollback: revert the commit.
