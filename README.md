# Dual App licensing server

This is the backend of Dual App. It does four jobs:

- **Sign-in and devices**: email codes, Google, Apple, and how many devices a user may have.
- **Licenses and sync**: signed licenses the app can check offline, and the list of linked accounts.
- **Billing**: plans, prices, Razorpay, RevenueCat, seats and refunds.
- **Business and Theja Admin**: the API for the Business console and for Theja staff.

New here? Read this page, run the server, then read [docs/architecture.md](docs/architecture.md).

| Document | For | What is in it |
| --- | --- | --- |
| [docs/architecture.md](docs/architecture.md) | Developers | Packages, layers, security, events, jobs, rules to keep |
| [docs/features.md](docs/features.md) | Developers and testers | Every feature: endpoints, classes, rules, errors |
| [docs/testing.md](docs/testing.md) | Testers | Test accounts, roles, checklists, error meanings |
| [docs/design.md](docs/design.md) | Background | The original design. The code wins where they differ |
| [CLAUDE.md](CLAUDE.md) | Everyone who changes code | Working rules, and the table of secrets |

## How it connects

```mermaid
flowchart LR
  App["Dual App (Flutter)"] -->|"/v1"| S["Licensing server"]
  Console["Business console"] -->|"/v1/business"| S
  Web["Website"] -->|"/v1/plans, /v1/account-deletion"| S
  Admin["Theja Admin (/admin on the website)"] -->|"/admin/v1"| S
  S --> DB[("MongoDB replica set")]
  S -->|"subscriptions, refunds"| RP["Razorpay"]
  RP -->|"webhook"| S
  S -->|"read subscriptions"| RC["RevenueCat"]
  RC -->|"webhook"| S
  S -->|"email"| Mail["SMTP server"]
```

- **Dual App** signs in, gets a license, and syncs linked accounts. In the stores it buys through RevenueCat.
- **Business console** is where a Business manages members, workspaces and billing.
- **Website** shows plans and prices, and lets a user delete their account.
- **Theja Admin** is for Theja staff only. It uses separate accounts and tokens.
- **Razorpay** takes desktop, web and all Business payments. **RevenueCat** covers App Store and Google Play.

The app also checks licenses with the public key from `GET /.well-known/jwks.json`.

## Tech stack

| Part | Used here |
| --- | --- |
| Language and framework | Java 25, Spring Boot 4.2, Spring WebFlux (nothing may block) |
| Database | MongoDB 8 through reactive Spring Data. It must be a replica set |
| Security | Spring Security, ES256 JWTs (Nimbus) |
| Helpers | Lombok, MapStruct, springdoc (Swagger UI) |
| Tests | JUnit 5, WebTestClient, StepVerifier, Testcontainers |
| Delivery | Docker, GitHub Actions, Amazon ECR |

## Run it on your machine

You need **Java 25** and **Docker** (Docker Desktop or Rancher Desktop). Maven comes with the repo (`./mvnw`).

### The easy way

Run `TestDualLicenseServerApplication` from the test sources, in your IDE or like this:

```bash
SPRING_PROFILES_ACTIVE=local APP_DEV_TOOLS_ENABLED=true ./mvnw spring-boot:test-run -Dspring-boot.run.main-class=app.dual.dual_license_server.TestDualLicenseServerApplication
```

This starts a throwaway MongoDB in Docker. It also uses the test settings in
`src/test/resources/config/application.yaml`, so sample plans are created for you.
The data is gone when you stop it.

- API: `http://localhost:8080`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- API document: `http://localhost:8080/v3/api-docs`
- Health: `http://localhost:8081/actuator/health/readiness`

### With your own MongoDB

```bash
docker run -d --name dual-mongo -p 27017:27017 mongo:8.0 --replSet rs0
```

```bash
docker exec dual-mongo mongosh --quiet --eval 'rs.initiate({_id:"rs0",members:[{_id:0,host:"localhost:27017"}]})'
```

```bash
SPRING_PROFILES_ACTIVE=local SPRING_MONGODB_URI='mongodb://localhost:27017/dual?replicaSet=rs0' ./mvnw spring-boot:run
```

A new database has **no plans**. Plans live only in the `plans` collection. Until a free plan
exists, nothing is allowed and the log says so. Create the plans in Theja Admin
(see [docs/testing.md](docs/testing.md#theja-staff)).

### Rancher Desktop

Testcontainers may not find Rancher's Docker, or may fail with "operation not supported" when it
mounts the socket. Set both of these before you run tests or the easy way above:

```bash
export DOCKER_HOST="unix://$HOME/.rd/docker.sock"
```

```bash
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

### Sign in locally

With the `local` profile no email is sent. The code is printed in the log as an `[OTP]` line.

## Settings

Settings come from environment variables. **Never put a secret in a file in this repo.** It is public.
The full table, with example formats, is in [CLAUDE.md](CLAUDE.md#secrets-and-running-the-image).

Locally you need none of these. Under `test` and `prod` the server refuses to start without the
ones marked **required**, and names what is missing.

| Variable | What it is for | |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `local`, `test` or `prod` | |
| `SPRING_MONGODB_URI` | Database connection | required |
| `APP_JWT_SIGNING_KEY` | Private key that signs tokens and licenses | required |
| `APP_JWT_ISSUER` | The `iss` value in every token | required |
| `APP_AUTH_CODE_PEPPER` | Secret used to hash email codes | required |
| `APP_DATA_KEY` | Key that encrypts phone numbers and usernames | required |
| `APP_AUTH_GOOGLE_CLIENT_IDS`, `APP_AUTH_APPLE_AUDIENCES` | Which Google and Apple apps may sign in | required |
| `APP_APPLE_TEAM_ID`, `APP_APPLE_KEY_ID`, `APP_APPLE_PRIVATE_KEY` | The Sign in with Apple key, to end that sign-in at Apple when an account is deleted. Off while any is empty. See [testing.md](docs/testing.md#sign-in-with-apple-key) | |
| `SPRING_MAIL_HOST`, `APP_MAIL_FROM` | Mail server and sender | required |
| `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | Mail sign-in | |
| `APP_RAZORPAY_KEY_ID`, `APP_RAZORPAY_KEY_SECRET`, `APP_RAZORPAY_WEBHOOK_SECRET` | Razorpay | required |
| `APP_REVENUECAT_SECRET_KEY`, `APP_REVENUECAT_PROJECT_ID`, `APP_REVENUECAT_WEBHOOK_AUTH` | RevenueCat | required |
| `APP_REVENUECAT_ALLOW_SANDBOX` | `true` accepts store sandbox purchases (testing) | |
| `APP_ADMIN_ALLOWED_DOMAIN` | Email domains of Theja staff, comma-separated (`theja.in,theja.com`) | required, set in the profile files |
| `APP_ADMIN_BOOTSTRAP_OWNER_EMAIL` | The first staff Owner, used while there is none | |
| `APP_MAIL_SITE_URL` | Website address used in staff invites | required, set in the profile files |
| `APP_MAIL_SUPPORT_EMAIL` | Where refund and deletion requests go | |
| `APP_REVIEW_ACCOUNT_EMAIL`, `APP_REVIEW_ACCOUNT_CODE` | The sign-in for App Store and Play reviewers: one email and its fixed 6-digit code. Off while either is empty. See [testing.md](docs/testing.md#app-store-and-play-review) | |
| `APP_DEV_TOOLS_ENABLED` | `true` turns on `POST /dev/businesses`. Refused under `prod` | |

If the signing key, pepper or data key is missing locally, the server makes a random one and logs a
warning. Tokens and encrypted data from before a restart then stop working.

### Profiles

| | `local` | `test` | `prod` |
| --- | --- | --- | --- |
| Required settings checked at start | no | yes | yes |
| Swagger UI | on | on | off |
| Test accounts (`testda…`) | on | on | refused |
| `POST /dev/businesses` | if you turn it on | if you turn it on | refused |
| Email | logged only | SMTP | SMTP |

## Run the tests

Docker must be running. The test server's build uses:

```bash
mvn -B package
```

The production build uses `./mvnw -B package` with its settings as environment variables. On your machine use:

```bash
./mvnw -B verify
```

One test class:

```bash
./mvnw -B test -Dtest=LicenseTests
```

- If your shell or IDE sets `APP_DEV_TOOLS_ENABLED=true`, some tests may fail because they expect it
  off. Add `-Dapp.dev-tools.enabled=false`.
- By default the tests keep many MongoDB containers open at once (17 in one run). With 4 GB of Docker
  memory this gets very slow. Add `-Dspring.test.context.cache.maxSize=3` to keep only a few.
- Run one build at a time, and close other containers.
- `IndexesTests` waits only about 2 seconds for indexes. On a busy machine it can fail by chance. Run it again alone.

More in [docs/testing.md](docs/testing.md#automated-tests).

## Branches and deploy

| Branch | What a push does | Workflow |
| --- | --- | --- |
| `main` | Nothing automatic. Work is merged here first | none |
| `test` | Tests, builds the image, pushes it to Amazon ECR, then restarts the test server | `.github/workflows/ci_test.yml` |
| `prod` | Tests, builds the image and pushes it to Amazon ECR. It does **not** deploy | `.github/workflows/ci.yml` |

If a test fails, no image is built. Because `main` has no workflow, run the tests yourself before merging to `test`.

The container serves the API on port 8080 and health on 8081. Keep 8081 internal.
Test site: `test-dualapp.theja.in`. Production site: `dualapp.theja.in`.
