# Proposal

## Why

The repository is a bare Spring Initializr project. Before any feature work (auth, licenses, sync, billing) can land, the service needs a working MongoDB connection, a safe default security posture, health checks an operator can probe, and a GitHub Actions pipeline that builds the jar and a Docker image with secrets injected from GitHub, never from the repository. This is phase 1 of `docs/design.md`.

## What Changes

- MongoDB connection configured from the environment only (no URI or credential in `application.yaml`); the app refuses to start in production without it.
- Actuator health checks: overall health, liveness and readiness (readiness includes MongoDB), served on a separate internal management port.
- Default security baseline: every route other than health is refused, with an RFC 9457 problem-details body, until phase 2 adds sign-in. Removes Spring Boot's generated-password fallback.
- Single-stage `Dockerfile` that copies the jar CI already built into a JRE image and runs it as a non-root user. Docker is used only from GitHub Actions.
- GitHub Actions workflow on push to `develop`: build with `./mvnw` passing build-time secrets as `-D` properties from GitHub secrets, then build the Docker image. Runtime secrets are passed as environment variables at `docker run`, which the user owns.

## Capabilities

### New Capabilities
- `runtime-configuration`: how the service obtains secrets and connection details (environment variables and system properties only) and fails fast when required ones are missing.
- `service-health`: liveness, readiness and overall health reporting, including MongoDB, and where it is reachable.
- `api-security`: the service's access-control baseline for HTTP routes and the shape of refusals; later phases extend it with token authentication.
- `ci-pipeline`: what the build pipeline does on each push (build, secret injection, image build) and what it must never do with secrets.

### Modified Capabilities

None (no existing specs).

## Impact

- Code: new `common` package (`MongoConfig`, `SecurityConfig`), `application.yaml` (non-secret settings only), test Testcontainers image pin.
- New files: `Dockerfile`, `.dockerignore`, `.github/workflows/ci.yml`.
- GitHub: repository or `production` environment secrets `MONGODB_URI` and `JWT_SIGNING_KEY` must exist; more are added as later phases need them.
- Ops: containers expose 8080 (API) and 8081 (management, internal only).
- Out of scope: deploying or running the image anywhere (owned by the user), pushing the image to a registry, the `develop` branch itself (created by the user), metrics and tracing (phase 6), new test suites beyond what this change needs to build.
