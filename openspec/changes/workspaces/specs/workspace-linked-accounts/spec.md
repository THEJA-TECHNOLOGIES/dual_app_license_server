## ADDED Requirements

### Requirement: Workspace linked accounts
Owner, Admin and the workspace's MANAGERs SHALL list, create, update and soft-delete them under `/v1/business`. Creating SHALL check the workspace's `allowedTypes` (409 `/problems/type-not-allowed`), `max-linked-accounts-per-workspace` (409 `/problems/plan-limit`) and that no live item in the workspace has the same identifier (409 `/problems/duplicate-identifier`).

#### Scenario: Duplicate identifier
- **WHEN** a second linked account with the same identifier is added to the same workspace
- **THEN** the response is 409 `/problems/duplicate-identifier`, while adding it to another workspace succeeds

### Requirement: Workspace identifiers are protected
Identifiers SHALL be stored encrypted, with an HMAC of the normalised identifier for duplicate checks. Linked accounts SHALL belong to the workspace, not to a person, so they stay when a member leaves.

#### Scenario: Delete leaves a tombstone
- **WHEN** a workspace linked account is deleted
- **THEN** it is kept with `deletedAt` set and a higher version

### Requirement: Member sync
`GET /v1/linked-accounts` for a Business user SHALL return the linked accounts of every non-archived workspace they can use (Owner and Admin: all) with `workspaceId`, plus a `workspaces` list. When the member's access changed after `since`, the answer SHALL be the full list with `full: true`. Personal writes SHALL stay 403 `/problems/personal-only`.

#### Scenario: Access removed
- **WHEN** a member loses their role in a workspace and syncs with `since`
- **THEN** the answer is the full list without that workspace's linked accounts
