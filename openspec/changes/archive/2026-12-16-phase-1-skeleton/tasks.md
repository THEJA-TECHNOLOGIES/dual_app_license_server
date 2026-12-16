# Tasks

## 1. Runtime configuration and MongoDB

- [x] 1.1 Confirm the Boot 4.2 MongoDB property name (`spring.mongodb.uri` vs `spring.data.mongodb.uri`) from the resolved `spring-boot-mongodb` metadata in the local Maven repo; verify by recording the confirmed name in design.md if it differs
- [x] 1.2 Add non-secret settings to `application.yaml` (app name, `spring.mongodb.representation.uuid: standard`, `auto-index-creation: false`, problem details on, graceful shutdown); verify the file has no URI, credential or key
- [x] 1.3 Add a startup check (`common/RequiredProductionSettings`, an `EnvironmentPostProcessor`) that makes the MongoDB URI required under the `prod` profile (a `${SPRING_MONGODB_URI}` placeholder in `application-prod.yaml` was tried first but failed with a driver error that did not name the setting); verify that starting the jar with `--spring.profiles.active=prod` and no URI fails with an error naming the setting
- [ ] 1.4 Create `common/MongoConfig` with a `ReactiveMongoTransactionManager` bean; verify `./mvnw verify` passes (`contextLoads`)
- [ ] 1.5 Pin `TestcontainersConfiguration` to `mongo:8.0`; verify `./mvnw verify` passes

## 2. Health checks

- [x] 2.1 Configure Actuator: management port 8081, expose only `health`, `show-details: never`, probes on, readiness = `readinessState,mongo`, liveness = `livenessState`; verify by running `TestDualLicenseServerApplication` and getting `UP` from `curl localhost:8081/actuator/health/liveness` and `/readiness`
- [x] 2.2 Verify health is internal and tracks MongoDB: `curl localhost:8080/actuator/health` returns no health report (401) and `curl localhost:8081/actuator/env` returns 401 with no data, and with MongoDB unreachable readiness returns 503 while liveness stays `UP`

## 3. Security baseline

- [x] 3.1 Create `common/SecurityConfig`: permit the health endpoint, deny everything else with a 401 problem-details entry point, and disable Basic, form login and CSRF; verify `curl -i localhost:8080/v1/me` returns 401 with `application/problem+json`, health on 8081 still returns 200, and the startup log has no generated password

## 4. Docker image

- [ ] 4.1 Add a single-stage `Dockerfile` (`eclipse-temurin:25-jre`, copy `target/dual-license-server-*.jar`, user 10001, expose 8080 and 8081) and a `.dockerignore`; verify `./mvnw -B package && docker build -t dual-license-server .` succeeds and `docker run -e SPRING_MONGODB_URI=<uri> -p 8081:8081 dual-license-server` answers liveness with `UP`
- [ ] 4.2 Verify the image carries no secrets: `docker history --no-trunc` and `docker inspect` show no secret values or secret-bearing env vars

## 5. GitHub Actions

- [x] 5.1 Look up the latest major versions of `actions/checkout` and `actions/setup-java`; verify by noting them in the workflow file
- [x] 5.2 Add `.github/workflows/ci.yml`: push on `develop`, `environment: production`, `permissions: contents: read`, Temurin 25 with Maven cache, `./mvnw -B package` with `-Dspring.mongodb.uri="${{ secrets.MONGODB_URI }}"` and `-Dapp.jwt.signing-key="${{ secrets.JWT_SIGNING_KEY }}"`, then `docker build` tagged with the commit SHA and `latest`; verify the YAML parses (`actionlint` if available) and contains no secret values
- [x] 5.3 Document the secrets contract in `CLAUDE.md` (GitHub secrets `MONGODB_URI` and `JWT_SIGNING_KEY`, their `-D` property names, the `docker run -e` env names, ports 8080 and 8081); verify the documented `docker run` command matches the Dockerfile and property names

## 6. Integration check

- [ ] 6.1 Run `./mvnw verify` from clean and confirm it passes, then confirm every spec scenario in `specs/` was covered by a verification above
