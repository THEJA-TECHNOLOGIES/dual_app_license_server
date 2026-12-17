# Spec Delta

## Purpose

Syncs the user's linked-account list (label, type, encrypted identifier, domain, color, order) between their devices.

## ADDED Requirements

### Requirement: List and sync
`GET /v1/linked-accounts` SHALL return the user's live linked accounts sorted by `order`, `serverTime` and `full: true`. With `?since=` within 90 days it SHALL return everything changed since then, deleted ones as `{id, deletedAt, version}`, and `full: false`; with an older `since` it SHALL return the full live list with `full: true`.

#### Scenario: Since includes tombstones
- **WHEN** an item is deleted after the app's last `serverTime`
- **THEN** `GET ?since=<serverTime>` lists it with `deletedAt` and its new version

#### Scenario: Since too old
- **WHEN** `since` is more than 90 days ago
- **THEN** the response has the live list and `full: true`

### Requirement: Create or update
`PUT /v1/linked-accounts/{id}` SHALL create the item if the id is new and the user has fewer live items than the plan's `maxLinkedAccounts` (-1 = unlimited), else answer 409 `/problems/plan-limit` with `limit`. For an existing own item it SHALL update only when the incoming version is greater and otherwise return the stored item unchanged with 200; a deleted item SHALL be returned as its tombstone and never resurrected. Another user's id SHALL be 404. Limits apply only to creating.

#### Scenario: Free limit
- **WHEN** a free user creates a third linked account
- **THEN** the response is 409 `/problems/plan-limit` with `limit` 2

#### Scenario: Stale version
- **WHEN** the incoming version is not greater than the stored one
- **THEN** nothing changes and the stored item is returned

#### Scenario: After downgrade
- **WHEN** a user above the new plan's limit updates an existing item
- **THEN** the update succeeds

### Requirement: Field rules
`label` SHALL be 1-60 characters after trimming; `type` one of WHATSAPP, INSTAGRAM, FACEBOOK, TELEGRAM, CUSTOM; `domain` a lower-case bare host (max 253), required for CUSTOM and absent for other types; `color` optional `#RRGGBB`. Violations SHALL be 400 with field errors.

#### Scenario: Custom without domain
- **WHEN** a CUSTOM item has no domain
- **THEN** the response is 400 with an error for `domain`

### Requirement: Delete, order, delete all
`DELETE /v1/linked-accounts/{id}` SHALL mark the own item deleted and bump its version (204, idempotent; 404 if not the user's). `PUT /v1/linked-accounts/order` with `[{id, order}]` SHALL set the order of the user's own items and raise the version of each item whose order changed, ignoring unknown ids (204). `DELETE /v1/linked-accounts` SHALL hard-delete all of the user's items (204). Writes SHALL be limited to 600 per hour per user.

#### Scenario: Delete then update
- **WHEN** a deleted item is PUT again with a higher version
- **THEN** the tombstone is returned and the item stays deleted
