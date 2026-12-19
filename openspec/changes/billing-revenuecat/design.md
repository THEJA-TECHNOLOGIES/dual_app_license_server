# Design

## Context

`billing-razorpay` added `subscriptions` (with `source` RAZORPAY or REVENUECAT), `billing_events`, `SubscriptionService` (user plan path, emails through `BillingEmailEvent`), `SubscriptionExpiryJob` and the webhook pattern. RevenueCat sells only Personal Plus and Pro on phones; the app logs in to RevenueCat with our user id, so `app_user_id` = user id.

RevenueCat docs (read for this change): webhook body `{api_version, event: {id, type, app_user_id, transferred_from[], transferred_to[], environment SANDBOX|PRODUCTION, store, cancel_reason, grace_period_expiration_at_ms, ...}}`, the dashboard `Authorization` value sent as is, 200 expected, up to 5 retries with the same id. API v2: `https://api.revenuecat.com/v2`, `Authorization: Bearer <v2 secret key>`. The customer's `active_entitlements` give only `entitlement_id` (no `lookup_key`); `GET /projects/{p}/customers/{c}/subscriptions` gives each subscription's `gives_access`, `status`, `auto_renewal_status`, `store`, `product_id`, `current_period_ends_at`, `ends_at`, `management_url`, `environment` and embedded `entitlements.items[].lookup_key`.

## Goals / Non-Goals

Goals: store purchases unlock plans, one paid plan per user, store emails, smallest change reusing part 1. Non-goals: Business through stores, receipts, cancelling store subscriptions, price display from stores, tests (later).

## Decisions

1. **Subscriptions list, not active entitlements.** One call (`limit=100`, `environment=production` unless `allow-sandbox`) gives access, lookup keys, store, dates, renewal and management URL; active entitlements would need a second call per entitlement for its `lookup_key`. *Alternative:* customer + entitlement lookups; rejected (more calls, project-configuration rate limit 60/min). Only the first page is read (a user has few subscriptions).
2. **`RevenueCatClient`** over `WebClient` (`app.revenuecat.base-url`, default `https://api.revenuecat.com`), 404 → empty list, other failures → `ApiException(PAYMENT_PROVIDER_ERROR)` naming RevenueCat; logs only status codes.
3. **Reuse `Subscription`.** One document per user: `externalId` = `revenuecat:<userId>`, `source` REVENUECAT is the provider, `currentPeriodEnd` is expiresAt (`ends_at`, else `current_period_ends_at`), `cancelAtPeriodEnd` = not willRenew (`auto_renewal_status` not `will_renew`, `will_change_product`, `requires_price_increase_consent` or `has_already_renewed`; always after a CANCELLATION event). New fields `store`, `productId`, `managementUrl`; new statuses BILLING_ISSUE, EXPIRED. EXPIRED sets `planEndedAt` so `GET /v1/billing/subscription` skips it; ACTIVE again clears it. No renames.
4. **Status.** BILLING_ISSUE event → BILLING_ISSUE; RENEWAL → ACTIVE; otherwise from the API (`in_billing_retry`, `in_grace_period` → BILLING_ISSUE, else ACTIVE); nothing giving access → EXPIRED. A refresh with no access and no stored document stores nothing.
5. **One paid source.** `SubscriptionService.applyUserPlan(userId)` picks the highest plan of RAZORPAY ACTIVE/PENDING and REVENUECAT ACTIVE/BILLING_ISSUE subscriptions (rank plus < pro), else free, and sets the user's `planCode` (not deleted, Personal only); it returns the plan before and after. Razorpay's user activation and back-to-free use it too, replacing the "another subscription pays" check.
6. **Razorpay queries stay Razorpay.** The helpers that cancel, change, find HALTED or LIVE subscriptions, and the expiry query, filter `source` RAZORPAY, so a RevenueCat document is never sent to Razorpay. `current(owner)` (the view) keeps all sources.
7. **Webhook** (`RevenueCatWebhookService`): header check (`MessageDigest.isEqual`; an empty configured value refuses everything), store the raw body in `billing_events` (duplicate key → 200), then TEST/SANDBOX skip, then refresh each user in turn with the event's type, cancel reason and grace end; errors saved like Razorpay's. 401 is `ErrorCode.UNAUTHORIZED`.
8. **Emails** from the refresh, only for webhook refreshes: INITIAL_PURCHASE → PLAN_ACTIVATED; paid plan A → paid plan B on any other event → PLAN_CHANGED; CANCELLATION with `cancel_reason` CUSTOMER_SUPPORT → BACK_TO_FREE if the user ended on free, other CANCELLATION → SUBSCRIPTION_CANCELLED; BILLING_ISSUE → new kind STORE_BILLING_ISSUE (template `store-billing-issue`, grace end in `BillingEmailEvent.nextChargeAt`); EXPIRATION → BACK_TO_FREE if ended on free. Once per event id follows from the stored event. For RevenueCat the listener has no price: `sendPlanActivated`/`sendPlanChanged` take a nullable amount (price shows "via <store>") and a `billedVia` (store name); manage links use `managementUrl`, else the store's subscriptions page.
9. **Sync** `POST /v1/billing/revenuecat/sync` in `BillingController`: Personal check, `RateLimiter` `rc-sync:<id>` 20/hour, refresh without event, then the subscription view.
10. **Checkout:** before "already subscribed", a USER owner with an ACTIVE REVENUECAT subscription is 409 `STORE_SUBSCRIPTION_ACTIVE`.
11. **Job:** REVENUECAT subscriptions not EXPIRED with `currentPeriodEnd` < now are refreshed one by one; errors logged.
12. **Deletion:** before deleting, the service checks for a REVENUECAT subscription ACTIVE or BILLING_ISSUE that renews; `confirm` returns it, the controller answers 200 `{storeSubscriptionActive: true}` or 204 as today. `AccountDeletedEvent` gains `storeSubscriptionActive`; `account-deleted.html` gains `${storeNote}` (empty or the cancel sentence). The admin delete keeps its response.
13. **Admin detail** adds nullable `revenuecat` (provider, store, planCode, status, expiresAt); no ids shown.
15. **Failed events are retried.** The hourly job re-processes stored `billing_events` (both sources) with an `error`, no `processedAt` and `receivedAt` within 3 days, from the stored payload; success sets `processedAt` and clears `error`, failure keeps the newest error. Emails are published only by the processing steps that succeed, so a failed run sends none.
14. **Config** `RevenueCatProperties` (`@ConfigurationProperties("app.revenuecat")`, toString hides secrets); `entitlements` default `personal_plus: plus`, `personal_pro: pro` (the request's pairs read as plan → lookup key, since plan codes are `plus` and `pro`).

## Risks / Trade-offs

- [Webhook burst hits the API limit (480/min)] → refresh per user; failures saved on the event, the hourly job and sync recover.
- [Promotional entitlements granted in the RevenueCat dashboard may not appear as subscriptions] → not covered; Theja grants plans through admin instead.
- [PRODUCT_CHANGE timing is not documented] → the email follows the refreshed plan, so it is sent when the change shows in the API.

## Migration Plan

No data exists; new fields and statuses only.
