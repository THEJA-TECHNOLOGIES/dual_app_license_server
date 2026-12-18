# Design

## Context

Business core added Businesses, members, invites and the console sign-in. Linked accounts today belong to one Personal user (`linked_accounts`, last-version-wins sync). Workspaces put linked accounts under a Business customer instead of a person.

## Decisions

- **Packages.** Workspaces live in `business` (`Workspace`, `WorkspaceMember`, `WorkspaceRole`, `WorkspaceService`, `WorkspaceController`). Workspace linked-account endpoints are served by `WorkspaceController` and implemented in `LinkedAccountService`, which reuses its validation, encryption and mapper. Bean dependencies stay one-way: `LinkedAccountService` -> `WorkspaceService` -> `BusinessService`; `BusinessService` and `MembershipService` use workspace repositories directly.
- **Caller and limits.** `WorkspaceService` reuses `BusinessService.caller(...)` and `BusinessService.limits(...)` (made package-private) so the Business always comes from the caller's membership and overrides apply the same way as in `GET /v1/business`.
- **Who manages a workspace.** Owner and Admin manage all workspaces through their Business role; a MANAGER manages only workspaces where they have that role; MEMBER and Billing get 403 `/problems/business-role-required`. A workspace of another Business, or an archived one for a MANAGER, is 404 `/problems/workspace-not-found`.
- **Name uniqueness** is checked in the service (case-insensitive, among non-archived workspaces of the Business), 409 `/problems/workspace-name-taken`; a rare race is accepted, like duplicate identifiers.
- **Archive and restore.** Archive sets `archivedAt` (and `accessChangedAt` for its members); restore needs `archivedAt` within 30 days (else 409 `/problems/restore-window-passed`) and a free workspace slot (409 `/problems/plan-limit`).
- **Workspace members.** `PUT .../members/{userId}` upserts the role; the target must be an ACTIVE member of the Business and not BILLING (409 `/problems/invalid-workspace-member`); Owners and Admins can be given a role but don't need one. The set-all endpoint replaces a member's roles in one transaction. Every change sets the member's `accessChangedAt`.
- **identifierHash** is HMAC-SHA256 of the trimmed, lower-cased identifier with a key derived from the data key (`DataCipher.hmac`), so duplicates are found without decrypting. Personal items keep it null; Personal behaviour is unchanged.
- **Business linked accounts.** The server creates the id (UUID) and version 1; PATCH and DELETE raise the version by one. Creating checks allowed types (409 `/problems/type-not-allowed`), the per-workspace limit (409 `/problems/plan-limit`) and duplicates (409 `/problems/duplicate-identifier`). Narrowing `allowedTypes` never deletes anything.
- **Member sync.** `GET /v1/linked-accounts` for a Business user returns items of the usable, non-archived workspaces (Owner/Admin: all) plus `workspaces`. With `since`, the answer is the full list (`full: true`) when `since` is older than the member's `accessChangedAt`, so items of workspaces they lost disappear on the device. Personal writes stay 403 `/problems/personal-only`.
- **Billing console-only.** BILLING invites have `usesSeat: false`. App sign-in (any device other than WEB) and refresh of an app session are 403 `/problems/console-only`; changing a role to BILLING frees the seat and revokes app devices; from BILLING (to ADMIN, none, or OWNER by transfer) needs a free seat (409 `/problems/not-enough-seats`). Billing can't hold workspace roles (409 `/problems/invalid-workspace-member`).
- **Console join.** `client: CONSOLE` + `SIGN_UP` needs a pending invite granting console access; verify also needs `inviteToken` naming that invite (400 when missing). It then joins exactly like the app sign-up, on a WEB device. Everything else is 403 `/problems/not-business-admin`.
- **Invite workspace roles** are stored on the invite (`workspaceRoles`) and applied in the join transaction, skipping workspaces archived or deleted meanwhile; joining sets `accessChangedAt`.

## Risks / Trade-offs

- Duplicate-identifier and name checks are not atomic: two concurrent creates can both pass. Accepted (rare, visible, fixable by deleting one).
- The sync returns the full list whenever access changed after `since`, which costs more bandwidth only right after a change.
- Archived workspaces are kept forever until the deletion job (later change).
