## ADDED Requirements

### Requirement: Site health
Staff SHALL see site failures aggregated per domain for a window (default 7 days, at most 90; optional platform and app version) with count, distinct users, kinds, platforms, top app versions, last seen and support status, sorted by count, and per domain a daily trend and the latest 20 reports without user ids.

#### Scenario: Window
- **WHEN** the window is longer than 90 days
- **THEN** it is 400

### Requirement: Site support
OWNER and SUPPORT SHALL upsert a site support entry for exactly one of a type or a domain (status, loginSync, up to 20 unsupported text patterns, note), audited `site-support.update`. Any signed-in user SHALL read all entries at `GET /v1/site-support` with an ETag; a matching `If-None-Match` SHALL be 304.

#### Scenario: Not modified
- **WHEN** the app sends the last ETag
- **THEN** the answer is 304
