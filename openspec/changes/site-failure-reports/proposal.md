# Proposal

## Why

Dual App reports websites that fail to load inside it, so we can find sites that don't work in Dual App (Theja Admin's Site health screen comes later).

## What Changes

- `POST /v1/reports/site-failures` (access token) with `{reports: [...]}`, 1 to 50 per call, 202 Accepted, 100 calls per hour per device.
- Each report saved as `SiteFailure` in `site_failures` with userId, deviceId and receivedAt; TTL 180 days on receivedAt; index on domain + receivedAt.
- No read endpoints.

## Capabilities

### New Capabilities
- `site-failure-reports`: receiving and keeping site failure reports.

### Modified Capabilities
None.

## Impact

- Code: new `report` package; `auth/SignInBudget` (report budget).
- API: one endpoint; `docs/openapi.yaml` regenerated.
