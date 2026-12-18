## 0. Console join with an invite
- [x] 0.1 CONSOLE + SIGN_UP on email start/verify for a console-granting pending invite; inviteToken required on verify; join on a WEB device; else 403 not-business-admin
- [x] 0.2 Tests: admin invite joins with biz/brole; no, expired, used or MEMBER-only invite 403; app sign-up unchanged

## 0b. Billing is console-only
- [x] 0b.1 BILLING invites usesSeat false; app sign-in and app refresh 403 console-only
- [x] 0b.2 Role change to BILLING frees the seat and revokes app devices; from BILLING needs a seat; transfer to Billing takes a seat
- [x] 0b.3 Tests for each rule

## 1. Documents
- [x] 1.1 Workspace, WorkspaceMember, WorkspaceRole and repositories; BusinessMember.accessChangedAt
- [x] 1.2 LinkedAccount businessId, workspaceId, addedBy, identifierHash; index workspaceId + updatedAt

## 2. Limits
- [x] 2.1 maxWorkspaces on create and restore; maxLinkedAccountsPerWorkspace on create (override first)

## 3. Workspace endpoints
- [x] 3.1 List, create, get, patch, archive, restore
- [x] 3.2 Workspace members list, put, delete; set-all workspace roles

## 4. Workspace linked accounts
- [x] 4.1 List, create in a workspace, patch, delete

## 5. Member sync
- [x] 5.1 GET /v1/linked-accounts for Business users with workspaces and full-on-access-change

## 6. Business core changes
- [x] 6.1 Invite workspaceRoles applied on join; manager console sign-in; remove deletes workspace roles; members list shows workspace roles

## 7. Docs and tests
- [x] 7.1 Workspace tests (limits, roles, linked accounts, sync, invites)
- [x] 7.2 docs/design.md and CLAUDE.md workspace parts; docs/openapi.yaml regenerated
- [x] 7.3 Full suite
