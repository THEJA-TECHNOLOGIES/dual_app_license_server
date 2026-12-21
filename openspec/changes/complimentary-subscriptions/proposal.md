# Proposal

## Why

Theja Admin currently has no way to grant a free/complimentary subscription to a Personal user or a Business (for beta testers, partners, support comps, or lifetime grants). In addition, `POST /v1/licenses` previously issued a hardcoded 7-day license with 14 days of grace instead of matching the user's or Business's subscription expiry (`currentPeriodEnd`) with 7 days of grace.

## What Changes

- **Subscription expiry & 7-day grace on licenses (`LicenseService`, `SubscriptionService`):**
  - `app.license.grace` is `7d` (down from `14d`).
  - `POST /v1/licenses` sets `exp` to the active paying subscription's `currentPeriodEnd` (Razorpay, RevenueCat, or Complimentary) when present and in the future, `now + app.license.valid-for` (`7d`) for Free, and `now + 365d` for `LIFETIME` complimentary subscriptions; `grace = exp + 7d`.
- **Complimentary subscriptions (`Subscription.Source.COMPLIMENTARY`):**
  - Three modes:
    - `FIXED`: custom `expiresAt` in the future; `cancelAtPeriodEnd = true` (expires after `expiresAt`).
    - `RECURRING`: auto-renewing free subscription on `MONTHLY` (30d) or `YEARLY` (365d) period; `cancelAtPeriodEnd = false`.
    - `LIFETIME`: permanent (`currentPeriodEnd = null`, `lifetime = true`, `cancelAtPeriodEnd = false`).
  - Stored in `subscriptions` (`externalId`: `comp:user:<userId>` or `comp:business:<businessId>`), one active complimentary subscription per owner (granting again updates/replaces it).
- **One paid source / highest tier:**
  - Personal: `SubscriptionService.applyUserPlan(userId)` picks the highest active plan across Razorpay (`ACTIVE`/`PENDING`), RevenueCat (`ACTIVE`/`BILLING_ISSUE`), and Complimentary (`ACTIVE`), else `free`.
  - Business: granting a complimentary subscription applies `planCode` (and optional `seats`) to the Business and all members via `BusinessService.applyPlan`; revoking or expiring reverts to any active Razorpay subscription on the Business or `business-free`.
- **Scheduled expiry & renewal (`SubscriptionExpiryJob`):**
  - `FIXED` complimentary subscriptions past `currentPeriodEnd` are marked `EXPIRED` with `planEndedAt = now` and the owner's plan is recalculated.
  - `RECURRING` complimentary subscriptions past `currentPeriodEnd` automatically advance `currentPeriodEnd` by 30d (`MONTHLY`) or 365d (`YEARLY`).
- **Theja Admin endpoints (`OWNER` role only, `reason` required, no TOTP step-up, audited):**
  - `POST /admin/v1/users/{id}/complimentary-subscription` (audited `user.complimentary-grant`)
  - `DELETE /admin/v1/users/{id}/complimentary-subscription` (audited `user.complimentary-revoke`)
  - `POST /admin/v1/businesses/{id}/complimentary-subscription` (audited `business.complimentary-grant`)
  - `DELETE /admin/v1/businesses/{id}/complimentary-subscription` (audited `business.complimentary-revoke`)
  - `GET /admin/v1/users/{id}` and `GET /admin/v1/businesses/{id}` include the active `complimentarySubscription` summary (nullable).

## Capabilities

### New Capabilities
- `complimentary-subscriptions`: OWNER-only admin grant/revoke of `FIXED`, `RECURRING`, and `LIFETIME` complimentary subscriptions for Personal users and Businesses, scheduled renewal/expiry, and subscription-aligned license expiry with 7-day grace.

### Modified Capabilities
- `licenses`: `POST /v1/licenses` uses `Subscription.currentPeriodEnd` when active (or `365d` for lifetime) with `7d` grace.
- `admin-access-users` & `admin-businesses`: detail responses include active complimentary subscription summary.

## Impact

- **Changed/new code:** `Subscription` (`Source.COMPLIMENTARY`, `lifetime` flag), `SubscriptionService`, `SubscriptionExpiryJob`, `LicenseService`, `LicenseProperties`, `application.yaml`, `AdminUserController`, `AdminUserService`, `AdminBusinessController`, `AdminBusinessService`, admin request/response DTOs, `ErrorCode`.
- **Tests & OpenAPI:** `LicenseTests`, new admin complimentary subscription tests, and regenerated `docs/openapi.yaml` via `OpenApiDocTests`.
