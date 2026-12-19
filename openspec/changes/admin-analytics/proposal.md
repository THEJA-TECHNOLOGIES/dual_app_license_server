# Proposal

## Why

Theja staff need a dashboard and analytics (growth, engagement, devices, linked accounts, Businesses, funnel, retention) to run the product. Some numbers can be recounted later from stored rows; totals that are only true on the day must be recorded daily or they are lost.

## What Changes

- `user_activity_days` rows carry `edition` and `businessId` (old rows count as Personal).
- `daily_stats`: one snapshot per IST day written by a nightly job at 02:00 IST (`app.analytics.nightly-enabled`, default true, false in tests), plus on startup when yesterday is missing; no backfill. `POST /admin/v1/analytics/snapshot` (OWNER) writes today's partial snapshot, audited.
- `GET /admin/v1/dashboard` (all roles): Personal and Business blocks, latest problems; money fields null.
- `GET /admin/v1/analytics/{tab}` for overview, growth, engagement, devices, linked-accounts, businesses, revenue, funnel, retention (all roles); `GET /admin/v1/analytics/export` CSV (OWNER, audited). Live numbers are aggregated and cached 5 minutes in memory; day totals come from snapshots.

Out of scope (billing): MRR, revenue, ARPU, churned MRR, renewals, failed renewals, refunds, overdue invoices, conversion by payment source. They are returned as null.

## Capabilities

### New Capabilities
- `admin-analytics`: activity edition, daily snapshots, dashboard, analytics tabs and export.

### Modified Capabilities
- None archived.

## Impact

- `user`/`auth`: `UserActivityDay` gains two fields, set in `SessionService`.
- `admin`: `DailyStats`, `DailyStatsService` (+ nightly job), `AdminDashboardService`, `AdminAnalyticsService`, their controllers and responses; `AnalyticsProperties`.
- Business console stats unchanged.
