# service-health Specification

## Purpose

Lets the operator and the hosting platform know whether the licensing server is alive and ready to serve traffic, including whether its MongoDB dependency is reachable.

## Requirements

### Requirement: Liveness probe
The service SHALL expose a liveness endpoint at `/actuator/health/liveness` that reports `UP` while the application is running, independent of MongoDB.

#### Scenario: App running, database down
- **WHEN** the service is running and MongoDB is unreachable
- **THEN** `GET /actuator/health/liveness` returns 200 with status `UP`

### Requirement: Readiness probe includes MongoDB
The service SHALL expose a readiness endpoint at `/actuator/health/readiness` that reports `UP` only when MongoDB is reachable.

#### Scenario: Database reachable
- **WHEN** MongoDB is reachable
- **THEN** `GET /actuator/health/readiness` returns 200 with status `UP`

#### Scenario: Database unreachable
- **WHEN** MongoDB is unreachable
- **THEN** `GET /actuator/health/readiness` returns 503 with status `DOWN`

### Requirement: Health is internal only
Health endpoints SHALL be served only on the management port (8081), not on the public API port (8080). Only the health endpoint SHALL be exposed over HTTP, and component details SHALL NOT be shown.

#### Scenario: Health on the management port
- **WHEN** a client calls `GET /actuator/health` on port 8081
- **THEN** the response is 200 with an overall status and no component details

#### Scenario: Health not on the API port
- **WHEN** a client calls `GET /actuator/health` on port 8080
- **THEN** the response is not a health report

#### Scenario: Other actuator endpoints hidden
- **WHEN** a client calls `GET /actuator/env` on port 8081
- **THEN** the response is 401 and no environment data is returned
