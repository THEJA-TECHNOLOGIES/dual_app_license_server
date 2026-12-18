# Proposal

## Why

A Business (usually an agency) serves several customers. Each customer's logins must be shared only with the people who work on that customer, survive staff changes, and be managed from the console or by a manager on the phone. Testing Business core also showed two gaps: invited admins can't join from the console, and Billing members should never use Dual App.

## What Changes

- Console join (fix): `client: CONSOLE` with `SIGN_UP` is allowed for an email with a pending invite that grants console access (OWNER, ADMIN, BILLING, or MANAGER of a live workspace); `inviteToken` required on verify; joins on a WEB device. Anything else stays 403 `/problems/not-business-admin`.
- Billing is console-only: BILLING invites and members don't use a seat; app sign-in and app refresh are 403 `/problems/console-only`; role changes to and from BILLING move the seat (409 `/problems/not-enough-seats`) and revoke app devices; transfer to Billing takes a seat.
- Workspaces (`workspaces`) and workspace roles MANAGER and MEMBER (`workspace_members`); `BusinessMember.accessChangedAt`.
- Limits `max-workspaces` and `max-linked-accounts-per-workspace` (Business override first) enforced on create and restore (409 `/problems/plan-limit`).
- `/v1/business/workspaces` CRUD, archive and restore (30 days), workspace members, and set-all roles `PUT /v1/business/members/{userId}/workspace-roles`.
- Workspace linked accounts: `LinkedAccount` gains `businessId`, `workspaceId`, `addedBy`, `identifierHash`; `/v1/business/linked-accounts` list, create in a workspace, patch, soft delete; 409 `/problems/type-not-allowed` and `/problems/duplicate-identifier`.
- Business members' Dual App sync: `GET /v1/linked-accounts` returns the linked accounts of the workspaces they can use plus a `workspaces` list; a full list when their access changed after `since`. Personal writes stay 403.
- Business core: invites carry `workspaceRoles` applied on join; managers may sign in to the console; removing a member deletes their workspace roles; the members list shows workspace roles.

Out of scope: Business policies, remote wipe, sign out everywhere, audit log, stats, "devices using it" counts, CSV export, deleting archived workspaces after 30 days.

## Capabilities

### New Capabilities
- `workspaces`: workspaces, workspace roles, limits and their endpoints.
- `workspace-linked-accounts`: linked accounts owned by workspaces and the members' sync.
- `business-console-access`: console join with an invite, Billing console-only, and manager console access.

### Modified Capabilities
- None archived yet (Business core is not archived); its affected rules are restated in `business-console-access`.

## Impact

- New in `business`: `Workspace`, `WorkspaceMember`, `WorkspaceRole`, repositories, `WorkspaceService`, `WorkspaceController`, DTOs and mapper methods.
- Changed: `BusinessMember`, `BusinessInvite`, `BusinessService`, `MembershipService`, `EmailCodeService`, `AuthService`, `SessionService`, `DeviceService`, `LinkedAccount`, `LinkedAccountService`, `ErrorCode`, `ProblemDoc`, `docs/openapi.yaml`, `docs/design.md`, `CLAUDE.md`.
