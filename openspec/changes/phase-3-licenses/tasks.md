# Tasks

## 1. Plan limits

- [x] 1.1 `PlanProperties.Plan` limits fields, `limits(planCode)`, yaml values; tests

## 2. License token

- [x] 2.1 `LicenseProperties` (`app.license.valid-for`, `grace`); `LicenseService` signing with `SigningKeys`; `typ: license+jwt`
- [x] 2.2 Access-token decoder rejects `license+jwt`; test

## 3. Licenses collection

- [x] 3.1 `License` document and repository (index on `userId`, TTL 90 days); saved on issue

## 4. Endpoint

- [x] 4.1 `POST /v1/licenses`, `LicenseResponse`, `LimitsResponse`, `LicenseMapper`, `SignInBudget.LICENSE` 60/h per device; tests

## 5. JWKS

- [x] 5.1 `GET /.well-known/jwks.json`, public path, cache header; tests

## 6. /v1/me limits

- [x] 6.1 `limits` on `MeResponse`; test

## 7. Docs and checks

- [x] 7.1 docs/design.md and CLAUDE.md licensing parts; `docs/openapi.yaml`
- [x] 7.2 Full `./mvnw verify` green
