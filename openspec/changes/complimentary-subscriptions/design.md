# Design

## Data Model

`Subscription` gains:
- `Source.COMPLIMENTARY`
- `boolean lifetime` (true only for `LIFETIME` complimentary subscriptions where `currentPeriodEnd == null`).

External ID convention (unique index `externalId`):
- Personal user: `comp:user:<userId>`
- Business: `comp:business:<businessId>`

This guarantees at most one complimentary subscription document per owner, upserted on grant and marked `EXPIRED` + `planEndedAt = now` on revoke or fixed expiry.

## Request & Response Contracts

### `GrantComplimentaryRequest`
- `planCode` (required, non-blank): `plus` / `pro` for Personal users; `business-plus` / `business-pro` for Businesses.
- `mode` (required): `FIXED | RECURRING | LIFETIME`.
- `expiresAt` (Instant, required when `mode == FIXED`, must be in the future).
- `period` (BillingPeriod `MONTHLY | YEARLY`, optional when `mode == RECURRING`, defaults to `MONTHLY`).
- `seats` (Integer, optional, Business only; must be `>= seatsInUse` when set, else defaults to current Business seats).
- `reason` (required, 5..500 chars).

### `AdminComplimentarySubscriptionResponse`
- `planCode`, `mode` (`FIXED | RECURRING | LIFETIME`), `period` (nullable), `seats`, `currentPeriodEnd` (nullable for `LIFETIME`), `createdAt`, `updatedAt`.

### Validation & Error Cases
- Caller must be `StaffRole.OWNER` (403 `/problems/admin-role-required` otherwise).
- No TOTP step-up required.
- `404` `/problems/user-not-found` or `/problems/business-not-found` if missing or deleted.
- `409` `/problems/business-member-personal-plan` (or `400` bad field) if granting a Personal complimentary subscription to a Business member, or if `planCode` does not match the owner's edition (`plus`/`pro` for Personal, `business-plus`/`business-pro` for Business).
- `400` if `mode == FIXED` and `expiresAt` is missing or not in the future.

## Scheduler (`SubscriptionExpiryJob`)

Runs hourly alongside `endExpiredPlans()`:
1. `expireComplimentarySubscriptions()`: finds `COMPLIMENTARY` + `ACTIVE` + `cancelAtPeriodEnd == true` + `currentPeriodEnd < now`, marks `EXPIRED` with `planEndedAt = now`, and recalculates owner plan (`applyUserPlan` for Personal; `applyBusinessFallbackPlan` for Business).
2. `renewRecurringComplimentarySubscriptions()`: finds `COMPLIMENTARY` + `ACTIVE` + `cancelAtPeriodEnd == false` + `lifetime == false` + `currentPeriodEnd < now`, advances `currentPeriodEnd` by 30 days (`MONTHLY`) or 365 days (`YEARLY`).
