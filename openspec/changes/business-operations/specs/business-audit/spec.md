## ADDED Requirements

### Requirement: Audit events
Every listed Business write SHALL append one audit event with actor, role, action, target, workspace, device label, IP and time, in the same flow (a failed audit write fails the request). Events SHALL never contain linked-account identifiers, codes or tokens, and SHALL never be updated or deleted.

#### Scenario: Linked account added
- **WHEN** a manager adds a linked account
- **THEN** an `account.add` event names the manager as MANAGER, the label as target and the workspace

### Requirement: Audit listing and export
Admins SHALL list events newest first within the last 365 days, filtered by user (actor or target), action, workspace, text and time, paged (size at most 100) with a total, and export the same as CSV (10,000 rows max, 10 per hour per Business).

#### Scenario: Member's recent activity
- **WHEN** an admin lists with `userId` of a member
- **THEN** events where the member is the actor or the target are returned
