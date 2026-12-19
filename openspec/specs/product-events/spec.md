# product-events Specification

## Purpose

TBD - created by archiving change server-gaps. Update Purpose after archive.

## Requirements

### Requirement: Product events
The server SHALL store at most one product event per user, type and IST day: `UPGRADE_VIEWED` from `POST /v1/events/upgrade-viewed` (validated source, 60 per hour per user) and `DEVICE_LIMIT_HIT` / `PLAN_LIMIT_HIT` where those 409s are thrown. A failed event write SHALL not fail the request.

#### Scenario: Once per day
- **WHEN** a user views the upgrade screen twice in a day
- **THEN** one event is stored
