# Spec Delta

## Purpose

Per-plan limits and features, read from `app.plans` until plans move to the database.

## ADDED Requirements

### Requirement: Plan limits from configuration
Each plan in `app.plans` SHALL define `max-devices`, `max-linked-accounts` (-1 = unlimited), `desktop`, `sync` and `login-sync`. Defaults: free 1 device, 2 linked accounts, desktop, sync, no login sync; plus unlimited devices, 4 linked accounts, desktop, sync, login sync; pro unlimited devices and linked accounts, desktop, sync, login sync. An unknown plan code SHALL get the free limits.

#### Scenario: Unknown plan
- **WHEN** limits are asked for plan code `gold`
- **THEN** the free limits are returned
