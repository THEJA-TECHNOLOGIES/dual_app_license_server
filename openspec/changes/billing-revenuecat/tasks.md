# Tasks

## 1. Config and client

- [x] 1.1 `RevenueCatProperties`, `application.yaml` (`app.revenuecat`, public path `/v1/webhooks/revenuecat`), `RequiredProductionSettings` (three secrets).
- [x] 1.2 `RevenueCatClient.subscriptions(userId)` over `WebClient` (404 → empty, errors → 502 `ApiException`).

## 2. Refresh and the one-paid-source rule

- [x] 2.1 `Subscription`: statuses BILLING_ISSUE, EXPIRED; fields store, productId, managementUrl. `ErrorCode.STORE_SUBSCRIPTION_ACTIVE`.
- [x] 2.2 `SubscriptionService.refreshRevenueCat(userId, event)`: map entitlements, upsert, status and renewal, `applyUserPlan`, emails.
- [x] 2.3 `applyUserPlan` used by Razorpay's user paths; Razorpay-only queries; checkout 409 for an ACTIVE store subscription.

## 3. Webhook and sync

- [x] 3.1 `RevenueCatWebhookService` and `POST /v1/webhooks/revenuecat`.
- [x] 3.2 `POST /v1/billing/revenuecat/sync` and the subscription view with store and management URL.

## 4. Emails, job, deletion, admin

- [x] 4.1 STORE_BILLING_ISSUE email; RevenueCat plan-activated and plan-changed without a price.
- [x] 4.2 Hourly job refreshes expired RevenueCat subscriptions.
- [x] 4.3 Account deletion: `storeSubscriptionActive` answer and email line.
- [x] 4.4 Theja Admin user detail shows the RevenueCat subscription.
- [x] 4.5 Hourly job runs again Razorpay and RevenueCat webhook events with a saved error from the last 3 days; success clears the error.

## 5. Docs

- [x] 5.1 `CLAUDE.md` (rule, three secrets rows) and `docs/design.md` (webhook, sync, one paid source).

## 6. Tests and checks (only when you ask)

- [ ] 6.1 Stub RevenueCat; tests for webhook auth, idempotency, sandbox, transfer, refresh mapping, one paid source, sync, checkout 409, job, deletion answer, emails; regenerate `docs/openapi.yaml`; full suite.
