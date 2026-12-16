# Tasks

## 1. Dependency and config

- [x] 1.1 Add `springdoc-openapi-starter-webflux-ui` 3.3.0 to `pom.xml`; note it under Stack in `CLAUDE.md` as user-approved
- [x] 1.2 `OpenApiConfig`: title "Dual App License Server", version `v1`, server `/`, `bearer-jwt` security scheme
- [x] 1.3 Docs disabled under profile `prod` (`application-prod.yaml`); `SecurityConfig` permits docs paths only when `springdoc.api-docs.enabled` is true

## 2. Annotations

- [x] 2.1 `@Tag`, `@Operation`, `@ApiResponse` (every status and `/problems/*` type), `@SecurityRequirement` on `AuthController`, `MeController`, `DeviceController`
- [x] 2.2 `@Schema` with examples on request/response records (device info, sign-in result/tokens, me, device view) and a `ProblemDoc` error schema

## 3. Checks

- [x] 3.1 `OpenApiDocTests`: docs served without a token, title and bearer scheme present, protected endpoints marked; regenerate and compare `docs/openapi.yaml`; commit the generated file
- [x] 3.2 Docs-disabled test: with docs off, `/v3/api-docs` and `/swagger-ui.html` return 401
- [x] 3.3 `./mvnw verify` green
