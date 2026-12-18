# Proposal

## Why

Dual App gets a Business edition next to Personal. A Business (often an agency) is set up by Theja; its people join only by invite, each using one seat, and Owners, Admins and Billing manage it from a web console built later. This change adds the server core: Business plans, the Business, member and invite records, joining at sign-up, member sign-in rules, console sign-in, member and profile management, and what Dual App sees.

## What Changes

- Plans `business-free`, `business-plus`, `business-pro` in `app.plans` with `max-workspaces`, `max-linked-accounts-per-workspace`, `included-seats`.
- New `business` package: `Business` (`businesses`), `BusinessMember` (`business_members`), `BusinessInvite` (`business_invites`). `User` gets `businessId`; members have `edition = BUSINESS` and their Business's plan code.
- Dev-only `POST /dev/businesses` (only with `app.dev-tools.enabled=true`, refused under `prod`) onboards a Business and invites its Owner.
- Invites: public preview `GET /v1/business/invites/{token}`; `POST /v1/business/invites` (seat check, per-email results, resend); `DELETE /v1/business/invites/{id}`.
- Joining: sign-up (email, Google, Apple, `/v1/auth/oauth/sign-up`) with a pending invite creates a Business member in one transaction; optional `inviteToken` gives 410 for an expired invite; a removed (disabled) member re-invited is re-activated on join.
- Sign-in, refresh and the access-token check refuse suspended members and Businesses (403).
- Console sign-in: `client: CONSOLE` on email start/verify, SIGN_IN only, Owner/Admin/Billing only, device platform `WEB` (never counted, never licensed).
- `/v1/business`: profile, members, roles, suspend/resume, remove, transfer ownership; role checked server-side on every call.
- Access token `biz` and `brole`; `/v1/me` `business`; personal `/v1/linked-accounts` 403 for Business users.
- Invite emails through events (`BusinessOwnerInvitedEvent`, `MemberInvitedEvent`).

Out of scope: workspaces and workspace roles, policies, remote wipe, sign out everywhere, audit log, stats, invoices and seat billing, Theja Admin, console TOTP, logo upload, cookie refresh tokens.

## Capabilities

### New Capabilities
- `business`: Business plans, records and dev onboarding.
- `business-invites`: inviting, previewing, revoking and joining.
- `business-sign-in`: member sign-in rules and console sign-in.
- `business-members`: profile, members, roles and ownership.

### Modified Capabilities
None (additive; existing Personal behaviour unchanged).

## Impact

- Code: new `business` package; changes in `auth` (AuthService, SessionService, EmailCodeService, request DTOs), `user` (User, UserService, MeResponse, UserMapper), `device` (Platform WEB, limit ignores WEB), `license` (403 for WEB), `linkedaccount` (personal only), `common` (PlanProperties, ErrorCode, ProblemDoc, RequiredProductionSettings, SecurityConfig, TokenService), `notification`.
- Config: `app.plans.business-*`, `app.dev-tools.enabled`, public path for the invite preview.
- API: new endpoints under tag "Business"; `docs/openapi.yaml` regenerated.
