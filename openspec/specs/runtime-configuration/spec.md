# runtime-configuration Specification

## Purpose

Defines how the licensing server obtains secrets and connection details, so that no secret ever lives in the repository, the image, or committed configuration.

## Requirements

### Requirement: Secrets come only from the environment
The service SHALL read every secret and connection detail (MongoDB URI, signing keys, provider keys, webhook secrets) from environment variables or JVM system properties. None SHALL appear in committed configuration files or in the Docker image.

#### Scenario: Repository holds no secrets
- **WHEN** the committed `application.yaml`, `Dockerfile` and workflow files are inspected
- **THEN** they contain no MongoDB URI, credential, key or secret value, only references to GitHub secrets or names of environment variables

#### Scenario: Environment variable configures MongoDB
- **WHEN** the container is started with `SPRING_MONGODB_URI` set to a reachable MongoDB
- **THEN** the service connects to that database

#### Scenario: System property configures MongoDB
- **WHEN** the build or the application is started with `-Dspring.mongodb.uri=<uri>`
- **THEN** the service uses that URI

### Requirement: Production startup fails without a database URI
When running with the `prod` profile, the service SHALL refuse to start if no MongoDB URI is configured, instead of falling back to a local default.

#### Scenario: Missing URI in production
- **WHEN** the service starts with profile `prod` and no MongoDB URI
- **THEN** startup fails with an error naming the missing setting

#### Scenario: URI present in production
- **WHEN** the service starts with profile `prod` and a valid MongoDB URI
- **THEN** startup completes
