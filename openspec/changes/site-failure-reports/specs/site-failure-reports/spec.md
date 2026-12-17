# Spec Delta

## Purpose

Collects reports of websites that fail to load in Dual App.

## ADDED Requirements

### Requirement: Report site failures
`POST /v1/reports/site-failures` with an access token and `{reports: [...]}` (1 to 50) SHALL save each report (type, domain, kind, errorCode, platform, osVersion, appVersion, engineVersion, occurredAt) with the caller's userId and deviceId and receivedAt, and answer 202. A domain that is not a lower-case bare host SHALL be 400. Calls SHALL be limited to 100 per hour per device. Reports SHALL expire 180 days after receivedAt.

#### Scenario: Valid batch
- **WHEN** a device sends two valid reports
- **THEN** the response is 202 and both are saved with its user and device

#### Scenario: Domain with a path
- **WHEN** a report's domain is `example.com/login`
- **THEN** the response is 400 and nothing is saved

#### Scenario: Too many
- **WHEN** a call has 51 reports
- **THEN** the response is 400
