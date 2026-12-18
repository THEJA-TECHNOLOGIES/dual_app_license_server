## ADDED Requirements

### Requirement: Workspaces and workspace roles
A workspace SHALL belong to one Business and hold that customer's linked accounts. Members MAY have a workspace role MANAGER or MEMBER per workspace. Owners and Admins SHALL manage every workspace through their Business role; a MANAGER SHALL manage only their workspaces; MEMBER and Billing SHALL get 403 `/problems/business-role-required`. Another Business's workspace SHALL be 404.

#### Scenario: Manager sees only own workspaces
- **WHEN** a MANAGER lists workspaces
- **THEN** only the workspaces they manage are returned

#### Scenario: Other Business's workspace
- **WHEN** an Owner reads a workspace id of another Business
- **THEN** the response is 404 `/problems/workspace-not-found`

### Requirement: Workspace limits
Creating or restoring a workspace SHALL keep the non-archived count within `max-workspaces` (Business override first, -1 unlimited), else 409 `/problems/plan-limit` with `limit`. Names SHALL be unique (case-insensitive) among the Business's non-archived workspaces (409 `/problems/workspace-name-taken`). Restore SHALL be allowed only within 30 days of archiving (409 `/problems/restore-window-passed`). Lower limits SHALL never delete anything.

#### Scenario: Over the workspace limit
- **WHEN** a Business at its workspace limit creates another workspace
- **THEN** the response is 409 `/problems/plan-limit` with `limit`

#### Scenario: Archive frees a slot
- **WHEN** a workspace is archived
- **THEN** another workspace can be created

### Requirement: Workspace members
Owner, Admin and the workspace's MANAGERs SHALL add, change and remove workspace roles; the target SHALL be an ACTIVE member of the Business and not BILLING (409 `/problems/invalid-workspace-member`). Owner and Admin SHALL set all of a member's roles at once in one transaction.

#### Scenario: Billing gets no workspace role
- **WHEN** a MANAGER adds a BILLING member to their workspace
- **THEN** the response is 409 `/problems/invalid-workspace-member`

### Requirement: Workspace access changes
Every workspace role change, and archiving or restoring one of a member's workspaces, SHALL set that member's `accessChangedAt`. Removing a member SHALL delete their workspace roles; suspending SHALL keep them. Invites MAY carry `workspaceRoles`, applied on join.

#### Scenario: Set all roles
- **WHEN** an Admin sets a member's roles to MANAGER of A and MEMBER of B
- **THEN** the member has exactly those two roles

#### Scenario: Invite with workspace roles
- **WHEN** an invite with `workspaceRoles` is used to join
- **THEN** the new member has those roles, except for workspaces archived meanwhile
