# Proposal

## Why

Billing part 1 sells Plus and Pro through Razorpay on desktop and web. Phones must sell through the App Store and Google Play, which Dual App does through RevenueCat. Part 2 makes store purchases unlock the same plans, keeps one paid plan per user whichever store sold it, and tells the user about store-side events with the existing billing emails.

## What Changes

- **Webhook** `POST /v1/webhooks/revenuecat` (public path): the `Authorization` header must equal `app.revenuecat.webhook-auth` (constant time, else 401 and nothing stored); each event stored once in `billing_events` by `event.id` (source REVENUECAT); TEST ignored, SANDBOX ignored unless `allow-sandbox`; the users named by `app_user_id` (and `transferred_from` / `transferred_to` on TRANSFER) are refreshed from RevenueCat, skipping anonymous and unknown ids and Business users. Always 200 after auth; errors saved on the event.
- **App sync** `POST /v1/billing/revenuecat/sync` (Personal users, 20 per hour): the same refresh for the caller, answering like `GET /v1/billing/subscription`.
- **Refresh** (`SubscriptionService.refreshRevenueCat`): RevenueCat API v2 lists the customer's subscriptions with their entitlements; those that give access are mapped through `app.revenuecat.entitlements` (lookup key → plan code), the highest tier wins. One `subscriptions` document per user with source REVENUECAT (store, product, period end, status ACTIVE / BILLING_ISSUE / EXPIRED, renewal, management URL). API failure throws (webhook saves the error, sync 502) and never downgrades.
- **One paid source per user:** a Personal user's plan is the higher of an ACTIVE or PENDING Razorpay subscription and an ACTIVE or BILLING_ISSUE RevenueCat one, else free; Razorpay's user plan path uses the same rule.
- **Emails** (existing templates): INITIAL_PURCHASE plan-activated, a plan change seen on refresh plan-changed, CANCELLATION subscription-cancelled (a refund: back-to-free), BILLING_ISSUE store-billing-issue, EXPIRATION back-to-free when the user ends on free. No receipts.
- **Other places:** `GET /v1/billing/subscription` shows the RevenueCat subscription (store, management URL); a Personal Razorpay checkout is 409 `/problems/store-subscription-active` while a RevenueCat subscription is ACTIVE; the hourly job refreshes RevenueCat subscriptions past their period end; account deletion answers 200 `{storeSubscriptionActive: true}` (else 204 as now) and the account-deleted email says to cancel in the store; Theja Admin user detail shows the RevenueCat subscription read-only.
- **Config:** `app.revenuecat.secret-key`, `project-id`, `webhook-auth` (required under `prod` and `test`), `allow-sandbox` (false), `base-url`, `entitlements`.
- **Docs:** `CLAUDE.md` (rule, three secrets rows), `docs/design.md` (webhook, sync, one paid source). `docs/openapi.yaml` later.

## Capabilities

### New Capabilities
- `revenuecat-billing`: RevenueCat webhook, app sync, refresh from the RevenueCat API, the one-paid-source rule, store emails, and the RevenueCat parts of subscription view, checkout, expiry job, account deletion and Theja Admin user detail.

### Modified Capabilities
(none: `razorpay-billing` is not yet archived; its user plan path now follows the one-paid-source rule, described here.)

## Impact

- **New code:** `billing/RevenueCatClient`, `RevenueCatProperties`, `RevenueCatWebhookService`, `RevenueCatController`; DTOs.
- **Changed code:** `Subscription` (statuses BILLING_ISSUE, EXPIRED; fields store, productId, managementUrl), `SubscriptionService` (refresh, user plan rule, Razorpay-only queries), `SubscriptionExpiryJob`, `BillingEmailEvent` (kind STORE_BILLING_ISSUE), email sender and listener, `AccountDeletionService` and controller, `AccountDeletedEvent`, `account-deleted.html`, `AdminUserService` and detail response, `ErrorCode`, `RequiredProductionSettings`, `application.yaml`.
- **No new dependencies.** Tests (later) stub RevenueCat like Razorpay.
- **Secrets:** `APP_REVENUECAT_SECRET_KEY`, `APP_REVENUECAT_PROJECT_ID`, `APP_REVENUECAT_WEBHOOK_AUTH`.
