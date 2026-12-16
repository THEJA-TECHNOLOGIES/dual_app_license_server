# Design

## Context

WebFlux only, reactive security with a JWT resource server; every non-public path needs a token. Errors are RFC 9457 problem details whose `type` URIs are listed in the phase 2 design. springdoc 3.3.0 is built on Spring Boot 4.2.0 and has a WebFlux starter.

## Goals / Non-Goals

**Goals:**
- One accurate document: endpoints, request/response shapes with examples, every status and problem type, which endpoints need a token.
- Swagger UI usable locally, including Authorize with an access token.
- Zero exposure in production.

**Non-Goals:**
- Hosting the docs anywhere; client SDK generation; documenting Actuator (it lives on port 8081).

## Decisions

- **Switch:** springdoc's own properties. Defaults (enabled) apply locally; profile `prod` sets `springdoc.api-docs.enabled=false` and `springdoc.swagger-ui.enabled=false` in `application-prod.yaml` (non-secret). `SecurityConfig` reads `springdoc.api-docs.enabled` (default true) and permits `/v3/api-docs/**`, `/swagger-ui.html`, `/swagger-ui/**` and `/webjars/swagger-ui/**` only when it is true, so a disabled deployment has nothing extra open.
- **Security scheme:** `bearer-jwt` (HTTP bearer, format JWT) defined once in `OpenApiConfig`; protected endpoints carry `@SecurityRequirement(name = "bearer-jwt")`.
- **Errors:** one `@Schema`-annotated documentation record `ProblemDoc` (type, title, status, detail, plus optional `maxDevices`, `devices`, `pendingSignIn`) referenced from each `@ApiResponse` with media type `application/problem+json`; each response description names its `/problems/*` type(s). The runtime keeps using `ProblemDetail`.
- **Version:** the fixed API version `v1`, not the build version, so `docs/openapi.yaml` stays stable across releases.
- **Drift test:** `OpenApiDocTests` (Testcontainers context, docs enabled) fetches `/v3/api-docs.yaml`; if it differs from `docs/openapi.yaml` (or the file is missing) it writes the new text and fails with a message to commit it. A random server port does not appear in the document because `OpenApiConfig` declares the server URL as `/`.

## Risks / Trade-offs

- **Annotation drift** (a new status not documented) is not caught by the file test; reviewers check `@ApiResponse` lists when endpoints change.
- **Dependency size** (Swagger UI webjar in the jar) is accepted for local use; it is not served in prod.
