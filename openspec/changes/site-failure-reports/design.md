# Design

## Decisions

- Package `report` (endpoint `/v1/reports/...`). Reuses `LinkedAccount.Type`, `Device.Platform` and the linked-account host pattern, so a domain is a lower-case bare host (no scheme, port, path or query).
- Bean validation on the batch (`@Size(min = 1, max = 50)`, each report `@Valid`), so errors are 400 with field errors such as `reports[0].domain`.
- `SiteFailureMapper` maps a request plus userId, deviceId, receivedAt and a new id to the document; saved with `insert`.
- Rate limit `SignInBudget.SITE_FAILURE_REPORT` 100/h per device.
- Indexes `domain_receivedAt` and TTL `receivedAt_ttl` 180 days.
