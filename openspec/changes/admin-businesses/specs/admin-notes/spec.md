## ADDED Requirements

### Requirement: Internal notes
Staff SHALL read notes on a user or Business (newest first); OWNER, SUPPORT and FINANCE SHALL add notes (1 to 2000 characters). Notes SHALL not be edited, deleted or audited.

#### Scenario: Viewer can't write
- **WHEN** VIEWER adds a note
- **THEN** it is 403 `/problems/admin-role-required`
