# Design

## Live vs snapshot
- Live (aggregations over stored rows, cached 5 minutes in memory per query, `app.analytics.cache-ttl`): sign-ups, identities, activity, product events, removed devices, deletions, Businesses created, members joined.
- Snapshot (`daily_stats`, one document per IST day, `_id` = day): totals of users, paying users, active app devices, linked accounts, users and workspaces at their limit, Businesses, seats. Written once; a duplicate key means another instance already wrote it (logged, skipped). A partial (manual) document is replaced by the nightly write.
- The nightly job runs at 02:00 IST for yesterday, so its counts are as of the run, about two hours after the day ends.

## Shapes
- Snapshot counts are split by edition (`PERSONAL`, `BUSINESS`); users and editions without a value count as Personal.
- Analytics tabs share one response: `tab`, `from`, `to`, `groupBy`, `ignoredFilters` (filter → figures that ignore it), `metrics` (name → number or null) and `series` (name → `[{period, value}]` or `[{period, <keys>}]`). The CSV export flattens it as `section,period,key,value`.
- Periods: `yyyy-MM-dd` (day), the Monday of the ISO week (week), `yyyy-MM` (month). Snapshot series take the last snapshot in each period.
- Users disabled per period come from the audit log (`user.disable`, `member.remove`), since users have no disabled time.

## Roles
- Dashboard and tabs: every role; money fields are null for everyone until billing. Snapshot and export: OWNER, audited.
