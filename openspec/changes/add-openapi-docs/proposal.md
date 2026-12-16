# Proposal

## Why

The Android/iOS app developers and reviewers need an accurate, browsable description of the `/v1` API (requests, responses, every `/problems/*` error) instead of reading controllers. A spec file generated from the code, and checked in CI, cannot drift from the server.

## What Changes

- Add `org.springdoc:springdoc-openapi-starter-webflux-ui` 3.3.0 (newest 3.x; built on Spring Boot 4.2.0). The user approved this new dependency; it is noted in `CLAUDE.md`.
- `OpenApiConfig`: API title "Dual App License Server", version, and a bearer-JWT security scheme so Swagger UI's Authorize button takes an access token.
- Annotate every controller (`AuthController`, `MeController`, `DeviceController`): `@Tag`, `@Operation`, `@ApiResponse` per status including each `/problems/*` type, `@SecurityRequirement` on protected endpoints, and `@Schema` examples on request/response records and problem details.
- `SecurityConfig`: permit `/v3/api-docs/**` and `/swagger-ui/**` (plus `/swagger-ui.html`) only when docs are enabled.
- Docs on by default (local), off under profile `prod`.
- A test regenerates `docs/openapi.yaml` from `/v3/api-docs.yaml` and fails when the committed file differs.

## Capabilities

### New Capabilities
- `api-docs`: the generated OpenAPI description and Swagger UI, when they are served, and the checked-in spec file that must match the code.

### Modified Capabilities
<!-- none: api-security requirements are unchanged; docs routes are covered by api-docs -->

## Impact

- `pom.xml` (one dependency), new `common/OpenApiConfig`, annotations on three controllers and their records, `SecurityConfig`, `application.yaml` / prod settings, new `docs/openapi.yaml`, `CLAUDE.md` stack note.
- No change to request handling or responses.
