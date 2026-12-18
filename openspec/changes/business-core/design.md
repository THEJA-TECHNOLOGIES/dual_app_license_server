# Design

## Context

Large but additive. CLAUDE.md change discipline: reuse AuthService/SessionService, EmailCodeService, UserService, DeviceService, PlanProperties, TokenService, ErrorCode/ApiException, RateLimiter, events, mappers, SecurityProperties.

## Decisions

- **Two business services.** `MembershipService` (repositories only, no `UserService`) holds what sign-in needs: preparing and completing a join, re-activating a removed member, the member/Business status check, console eligibility. `UserService`, `AuthService`, `SessionService`, `EmailCodeService` and the token decoder call it. `BusinessService` (onboarding, invites, members, profile) builds on `UserService`, `DeviceService` and `MembershipService`. This avoids a bean cycle.
- **Member plan.** On join the user's `planCode` is set to the Business's plan code, so device limits, the `plan` claim, licenses and `/v1/me` limits work unchanged. A later plan change of a Business must update its members.
- **Invites are marked used, not deleted.** The preview must show `USED`, so joining sets `usedAt`; "pending" means `usedAt` null and `expiresAt` in the future. The TTL index removes invites 30 days after `expiresAt`, so `EXPIRED` and `USED` stay visible for a while. Re-inviting the same email in the same Business replaces the row (new token, 7 days, `usedAt` cleared).
- **Joining.** `UserService.create` asks `MembershipService.prepareJoin(email, inviteToken)` (inside its transaction): an `inviteToken` whose invite (for this email) has expired is 410; the newest pending invite for the email joins, unless its Business is SUSPENDED (403). The user is created BUSINESS with `businessId` and the Business plan, then `completeJoin` inserts the member (role from the invite; `usesSeat` from the invite: true, or the Owner's onboarding choice), marks the invite used and, for an OWNER invite, sets `ownerUserId`.
- **Re-joining.** A removed member is DISABLED, BUSINESS, without `businessId` or membership. If such a user has a pending invite, email start (`SIGN_UP` or `SIGN_IN`), social `SIGN_UP` and sign-in re-activate the same user on join (`AuthService.startSession`), instead of 409/403.
- **Status checks.** `MembershipService.check(user)` returns the caller's `businessId`/`businessRole` (null for Personal) or errors 403 `member-suspended` / `business-suspended` (with `reason`). Used by sign-in, `/complete` and refresh (before rotation). The access-token decoder also refuses; it throws a `BadJwtException` subtype carrying the error code, and the entry point renders that problem type (403) instead of the generic 401.
- **Console.** `client` (`APP` default, `CONSOLE`) on email start/verify. CONSOLE: `SIGN_IN` only (400 otherwise); start and verify require an ACTIVE member with role OWNER/ADMIN/BILLING in a non-suspended Business, else 403 `not-business-admin` (also for unknown or Personal emails), `business-suspended` or `member-suspended`. Verify signs in with the request's device but platform `WEB`. The app paths refuse `WEB` (400), so it cannot be used to skip the device limit. `DeviceService` ignores WEB devices when counting and listing at the limit; `LicenseService` answers 403 `/problems/no-license-for-web` for a WEB device.
- **Seats.** total = `included-seats` when the plan has them (business-free), else `Business.seats`. used = members with `usesSeat` (suspended members keep their seat). invited = pending invites with `usesSeat`. A request needing more than total − used − invited is refused whole: 409 `not-enough-seats` with `freeSeats` and `needed`; resends need no new seat.
- **Roles.** Every `/v1/business` call loads the caller's membership (never a Business id from the URL); a non-member or a too-low role is 403 `business-role-required`; another Business's member or invite is 404. Only the Owner grants or removes ADMIN/BILLING, nobody sets OWNER outside transfer (400), the Owner cannot be changed, suspended or removed (409 `owner-change-not-allowed`), Admins cannot act on other Admins (403). Transfer needs an ACTIVE ADMIN or BILLING target (409 `invalid-transfer-target`) and runs in one transaction.
- **Remove.** `POST /v1/business/members/{userId}/remove` with an optional `reason` in the body (not the query string, which reaches access logs). Deletes the membership and clears `businessId`, sets the user DISABLED (one transaction), then revokes all devices. Suspend revokes all devices too.
- **Invite preview path.** `GET /v1/business/invites/*` is public; `DELETE /v1/business/invites/*` is listed under `authenticated-paths` so it stays protected.
- **Dev onboarding.** `DevBusinessController` is `@ConditionalOnProperty(app.dev-tools.enabled=true)` under the public `/dev/**` path; `RequiredProductionSettings` fails startup when it is true under `prod`. It returns the raw invite token so a developer (and tests) can join.
- **Tokens.** New `issueAccessToken` overload adds `biz` and `brole`; the existing one stays.

## Risks / Trade-offs

- Concurrent invites can overshoot seats by a few; the next request is refused.
- A Business plan change (later) must also update its members' `planCode`.
