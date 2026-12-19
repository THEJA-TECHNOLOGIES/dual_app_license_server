# Design

## Context

See proposal.md for why. What the code has today:
- Limits come from `common/PlanProperties` (`app.plans.<code>`), injected in 12 classes that call only `limits`, `maxDevices` and `hasUnlimitedDevices`; mappers turn `PlanProperties.Plan` into responses.
- The admin plan change (`AdminBusinessService.changePlan`) checks seats in use, saves the Business and sets every member's `planCode` in one transaction, then audits `business.plan-change`.
- `Business.Status` has GRACE and RESTRICTED, but nothing reads them. The user decided: GRACE changes nothing, and RESTRICTED gives every member `business-free` limits until a successful charge, deleting nothing.
- Scheduling is on (`NightlyStatsJob`); `StaffAccess.caller/stepUp`, `RateLimiter.check`, `StaffAuditService`, `AuditService`, `RequiredProductionSettings`, `SmtpEmailSender.send(template, values)` and the six billing templates already exist. There is no `billing` package and no WireMock dependency.
- `docs/design.md` has no "Business billing via invoices" line (checked): the Payments section gains the Razorpay subscription line instead.

## Goals / Non-Goals

**Goals:**
- Call sites change only the injected type (`PlanProperties` → `PlanCatalog`), keeping `PlanProperties.Plan` as the limits type, so mappers and responses don't change.
- One code path for "set a Business's plan and seats plus every member's `planCode`", used by the admin plan change, Business activation, RESTRICTED and the end of a Business subscription.
- Every payment change is idempotent: verify and webhook in either order, repeated events, the hourly job run twice.

**Non-Goals:**
- RevenueCat, store purchases, refunds, invoices for offline payment, lifetime plans, proration display, coupons, tax (GST) invoices.

## Decisions

1. **Plans live in `billing`.** `billing/Plan` (collection `plans`, `_id` = code, `limits` = `PlanProperties.Plan`), `billing/PlanCatalog`, `billing/PlanPrice` (collection `plan_prices`, compound index `planCode, region, period, createdAt`). Edition comes from the code (`business-` prefix), the display name from the names the emails already use, and `paid` is false for `free` and `business-free`. *Alternative:* a `plan` area package; rejected because CLAUDE.md lists the areas and billing owns plans.

2. **Seeding and loading at startup, then a 60-second reload.** An `ApplicationRunner` inserts each missing code (`insert` and ignore duplicate key, so two instances starting together are safe) and then loads every plan into an `AtomicReference<Map<String, Plan>>`. This is startup work, not a request path, so it blocks with a comment saying why. `@Scheduled(fixedDelay = 60s)` reloads; an admin edit reloads right after saving. Unknown code → `free`, as `PlanProperties.limits` does today. `app.plans` stays as the seed only. *Alternative:* read Mongo on every limit check; rejected because every request path would pay for it.

3. **Business plan application moves into `BusinessService.applyPlan(business, planCode, seats)`**, copied from `AdminBusinessService.changePlan`'s transaction (Business saved, members' `planCode` set); `changePlan` then calls it, with its seat check and audit unchanged. RESTRICTED sets only the members' `planCode` to `business-free` and keeps the Business's `planCode` and seats; `BusinessService.limits(b)` and joining (`MembershipService.asMember`) use `business-free` while the Business is RESTRICTED. Back to ACTIVE sets members to the Business's plan again.

4. **Razorpay over `WebClient`.** `billing/RazorpayClient` is built from the shared `WebClient.Builder` with basic auth (key id and secret) and `app.razorpay.base-url`. It covers: plans create, list (paged, `count=100`) and fetch; subscriptions create, fetch, update (`plan_id`, `quantity`, `schedule_change_at`) and cancel (`cancel_at_cycle_end`). A 4xx or 5xx becomes `ApiException(PAYMENT_PROVIDER_ERROR)` (502) whose detail is Razorpay's `error.description`, never our own exception text. `RazorpayProperties` gives no secret in `toString`. *Alternative:* the Razorpay Java SDK; rejected because it blocks and CLAUDE.md forbids it.

5. **Tests stub Razorpay with the JDK's `com.sun.net.httpserver.HttpServer`** (a `FakeRazorpay` test helper on a random port, set through `@DynamicPropertySource`). It records each request's method, path and JSON body and answers from canned responses. The real client code, auth header and request bodies are tested, with no new dependency. *Alternative:* WireMock, which needs your approval as a new dependency; a fake client bean was also possible but would leave the HTTP code untested.

6. **Subscriptions and payments** (`billing/Subscription`, `billing/Payment`).
   - Unique index on `externalId` (Razorpay subscription id), index on `ownerType + ownerId`. Unique index on `payments.razorpayPaymentId`.
   - "Already subscribed" means status ACTIVE or PENDING. A checkout whose owner has a HALTED one first cancels it at once (`cancel_at_cycle_end` 0), marks it CANCELLED, then creates the new one; a failed cancel fails the checkout with 502.
   - Abandoned CREATED rows are ignored, and Razorpay expires them.
   - A new field `planEndedAt` marks that the plan was taken away. This makes "end at period end" idempotent for both the webhook and the hourly job.
   - A new field `cancelRetryAt` (set when an immediate cancel failed, cleared when Razorpay accepts it) marks a cancel the hourly job must retry.

7. **Activation is one conditional update.** Verify, `subscription.activated` and `subscription.charged` all run a `findAndModify`: status not ACTIVE → ACTIVE, with the period end set.
   - Only the call that changed the status applies the plan and sends plan-activated. A charge for an already-ACTIVE subscription only moves the period end and stores the payment.
   - Verify reads `current_end` by fetching the subscription from Razorpay.
   - Payments are inserted by `razorpayPaymentId`, and a duplicate key means already stored (no second receipt).

8. **Webhook.**
   - The controller takes `@RequestBody byte[]` and the two headers, and makes one service call.
   - The service compares HMAC-SHA256 of the bytes in constant time (`MessageDigest.isEqual`), and only then parses them with the shared JSON mapper.
   - It inserts `billing_events {_id: eventId, source: RAZORPAY, type, payload, receivedAt}`. A duplicate key returns 200 at once.
   - It then processes the event. On error it stores `error` (the exception class and Razorpay ids only), logs it and still returns 200.
   - The subscription is found by `payload.subscription.entity.id`. An unknown one is stored as an error.

9. **Upgrade or downgrade.** Plans are ranked (`plus` < `pro`, `business-plus` < `business-pro`). An upgrade is a higher plan, or the same plan with YEARLY replacing MONTHLY. Upgrades use `schedule_change_at: now` and are applied from `subscription.updated`. Downgrades use `cycle_end`.

10. **Seats.**
    - An increase is sent with `now` and also applied to the Business at once (audited `seats.add`).
    - A decrease is checked against seats in use, sent with `cycle_end` and audited `seats.remove`. The Business keeps its seats until `subscription.updated` reports the new quantity.

11. **Emails go through one event.** `billing/event/BillingEmailEvent(kind, ownerType, ownerId, subscriptionId, paymentId)` is published after the write (with `TransactionalEventPublisher` when inside a transaction). `EmailNotificationListener` loads the data and calls six new `EmailSender` methods.
    - **Amounts:** minor units divided by the currency's fraction digits, formatted with `en-IN` for INR (₹50.00) and `en-US` otherwise. A Business amount is the per-seat price × seats.
    - **Dates:** in IST, as the other emails show them.
    - **Manage links:** `app.mail.pricing-url` for Personal and `app.mail.console-url + "/billing"` for Business.
    - **`lockedCount` (back-to-free):** for Personal, the live Personal linked accounts above the free limit. For a Business, its workspaces above `business-free` `max-workspaces`.
    - **Recipients:** Business emails go to `billingEmail`, else the Owner's email.

12. **Who may call.** Personal endpoints check `edition == PERSONAL` (403 `/problems/personal-only`). Business endpoints use `BusinessService.caller(userId, OWNER, BILLING)`. Admin plan edits are OWNER with step-up; prices are OWNER and FINANCE with step-up, except deactivate and the reads, which need no step-up. Checkouts are rate-limited with `RateLimiter.check("checkout:" + id, 10, 1h)`.

13. **Public `GET /v1/plans`.** Built from the catalog's in-memory copy plus one query over active prices. The controller returns a `ResponseEntity` with `Cache-Control: public, max-age=300`. Region is upper-cased; anything that isn't two letters, or has no prices, falls back to `US`.

14. **Deleting an owner cancels at once.** `SubscriptionService.cancelForDeletion(ownerType, ownerId)` cancels each CREATED, ACTIVE, PENDING or HALTED subscription with `cancel_at_cycle_end` 0 and sets CANCELLED. A Razorpay failure sets `cancelRetryAt` and logs the subscription id only; the method never fails, so the deletion goes ahead. It is called from account deletion (`user` package, before the user becomes a tombstone; this covers the admin delete too) and from `BusinessService.deleteBusiness` (before the tombstone; repeating a delete finds nothing left to cancel). Cancel on a HALTED subscription uses the same immediate call.

15. **Hourly job** (`billing/SubscriptionExpiryJob`, `@Scheduled(cron = "0 5 * * * *")`). It finds CANCELLED or COMPLETED subscriptions with `currentPeriodEnd < now` and `planEndedAt == null`, and ends each one as the webhook would (skipping owners that are deleted). It also retries every subscription with `cancelRetryAt` set, clearing it once Razorpay accepts the cancel (an "already cancelled" answer counts as accepted). Tests call its method directly.

16. **New error codes:**
    - `ALREADY_SUBSCRIBED` (409, with `source`)
    - `INVALID_PAYMENT_SIGNATURE` (400)
    - `PAYMENT_PROVIDER_ERROR` (502)
    - `NO_PRICE` (404)
    - `NO_SUBSCRIPTION` (404)
    - `PLAN_NOT_FOUND` (404)
    - `PRICE_NOT_FOUND` (404)

    `PERSONAL_ONLY` and `NOT_ENOUGH_SEATS` already exist.

17. **Config.** `app.razorpay.key-id`, `key-secret`, `webhook-secret` (empty in `application.yaml`) and `base-url` (default `https://api.razorpay.com`). The first three are added to `RequiredProductionSettings`. `/v1/plans` and `/v1/webhooks/razorpay` are added to `public-paths`.

## Risks / Trade-offs

- [Razorpay plan and subscription updates have limits (for example, UPI mandates can't change amount upward; some updates only allowed on card subscriptions)] → Razorpay's error comes back as 502 with its message; the console shows it. Cancel-and-resubscribe stays possible.
- [`subscription.cancelled` may arrive at cancel time or at cycle end depending on how it was cancelled] → the plan ends only once `currentPeriodEnd` has passed, by the webhook or the hourly job, whichever is first.
- [Several instances reload plans independently] → at most 60 seconds of different limits; nothing is deleted when limits drop, so the gap is harmless.
- [Razorpay is down for a long time after a deletion, so the customer might be charged before the retry succeeds] → the hourly job retries; Theja can also cancel in the Razorpay dashboard and refund.
- [Webhook processing bugs are swallowed with 200] → `billing_events.error` keeps them for replay; errors are logged at WARN with event id and type only.
- [The in-memory catalog is empty if loading fails at startup] → startup fails instead of serving `free` to everyone.

## Migration Plan

No live users or subscriptions yet, so nothing migrates. Indexes are declared on the documents (`auto-index-creation`). The first start seeds `plans` from `app.plans`. Before deploying, set `APP_RAZORPAY_KEY_ID`, `APP_RAZORPAY_KEY_SECRET` and `APP_RAZORPAY_WEBHOOK_SECRET`, and in the Razorpay dashboard point the webhook at `/v1/webhooks/razorpay` with the subscription and `payment.failed` events. Then link the four existing Razorpay plans in Theja Admin. To roll back, deploy the previous image: the new collections are simply unused.
