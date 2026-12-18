## ADDED Requirements

### Requirement: Business stats
Admins SHALL get live dashboard numbers: seats, workspaces used and limit, linked accounts total and added in 30 days, active members today and in 7 days, signed-in app devices, active members per day for 30 days, and per non-archived workspace linked accounts and limit.

#### Scenario: Archived workspace
- **WHEN** a workspace is archived
- **THEN** it is not in `perWorkspace` and not counted in `workspaces.used`
