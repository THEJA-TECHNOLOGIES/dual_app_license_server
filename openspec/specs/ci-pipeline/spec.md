# ci-pipeline Specification

## Purpose

Defines what the GitHub Actions pipeline does on each push: build the service with secrets injected from GitHub, and produce a Docker image that carries no secrets.

## Requirements

### Requirement: Build on push to dev
The pipeline SHALL run on every push to the `dev` branch, in the `production` GitHub environment, and build the jar with the Maven wrapper using Java 25.

#### Scenario: Push to dev
- **WHEN** a commit is pushed to `dev`
- **THEN** the workflow runs and the Maven build completes, or the run fails if the build fails

#### Scenario: Push to another branch
- **WHEN** a commit is pushed to a branch other than `dev`
- **THEN** the workflow does not run

### Requirement: Build-time secrets passed as system properties
Secrets the Maven build needs SHALL be passed to `mvnw` as `-D<spring.property>` from GitHub secrets (through step `env` and quoted `"$VAR"`, so JSON values arrive intact). Currently these are `MONGODB_URI` and `JWT_SIGNING_KEY`; later phases add more the same way.

#### Scenario: Secrets reach the build
- **WHEN** the workflow runs with the GitHub secrets set
- **THEN** the Maven build receives them as system properties, and their values are masked in the logs

### Requirement: Image built from the CI jar without secrets
After a successful build, the pipeline SHALL build a Docker image from the jar it just produced. The image SHALL contain no secret values; runtime secrets are supplied as environment variables when the container is started.

#### Scenario: Image built
- **WHEN** the Maven build succeeds
- **THEN** the workflow builds image `dual-license-server` from the repository `Dockerfile`

#### Scenario: Image holds no secrets
- **WHEN** the built image's layers and configuration are inspected
- **THEN** no secret value or secret-bearing environment variable is present

### Requirement: Least-privilege workflow
The workflow SHALL request only the permissions it needs (`contents: read`) and SHALL use the latest major versions of the GitHub actions it uses.

#### Scenario: Workflow permissions
- **WHEN** the workflow file is inspected
- **THEN** it declares `contents: read` and no write permissions
