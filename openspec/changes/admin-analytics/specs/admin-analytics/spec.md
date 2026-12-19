## ADDED Requirements

### Requirement: Activity rows carry edition
Each `user_activity_days` row SHALL record the user's edition and Business id; rows without an edition SHALL count as Personal.

#### Scenario: Business member active
- **WHEN** a Business member signs in
- **THEN** the day's row has edition `BUSINESS` and the Business id

### Requirement: Daily snapshots
The server SHALL write one `daily_stats` document per IST day at 02:00 IST for the day before (and on startup when it is missing), never twice, and SHALL let an OWNER write today's partial snapshot, audited.

#### Scenario: Second write skipped
- **WHEN** a snapshot for a day already exists
- **THEN** the nightly write for that day is skipped

### Requirement: Dashboard and analytics
`GET /admin/v1/dashboard` and `GET /admin/v1/analytics/{tab}` SHALL serve every staff role, with live numbers aggregated from stored rows and day totals from snapshots; billing figures SHALL be null; ranges SHALL be at most 400 days; filters that do not apply SHALL be listed in `ignoredFilters`. OWNER SHALL export a tab as CSV, audited.

#### Scenario: Money fields
- **WHEN** any role reads the dashboard
- **THEN** MRR, churn, failed renewals, overdue invoices and latest payments are null
