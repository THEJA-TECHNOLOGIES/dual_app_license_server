# Spec Delta

## Purpose

Records which users were active on which UTC day, with platform and app version, for later analytics.

## ADDED Requirements

### Requirement: Daily activity row
On every successful sign-in and token refresh the service SHALL ensure one `user_activity_days` row exists for the user and the current UTC day (`yyyy-MM-dd`), inserting it with platform, app version and `firstSeenAt` if missing and never updating it. Rows SHALL be unique per user and day and expire 400 days after `firstSeenAt`. Recording SHALL NOT fail or delay the request; errors are logged.

#### Scenario: Two refreshes in one day
- **WHEN** a user refreshes twice on the same UTC day
- **THEN** exactly one activity row exists for that user and day

#### Scenario: Activity write fails
- **WHEN** writing the activity row fails
- **THEN** the refresh still succeeds
