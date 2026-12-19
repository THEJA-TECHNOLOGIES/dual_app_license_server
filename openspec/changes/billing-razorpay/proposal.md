# Proposal

## Why

Dual App can't take money yet: plans live in `application.yaml`, there are no prices, and every Business plan and seat count is set by hand in Theja Admin. Billing part 1 lets Personal users on macOS, Windows and the web, and every Business, subscribe through Razorpay, with prices per region managed in Theja Admin and no restart for plan edits. Store purchases (RevenueCat) come in part 2.

## What Changes

- **Plans in the database.** A `plans` collection (`_id` = plan code), seeded once at startup from `app.plans` (an existing document is never overwritten); after that the database is the source of truth. A `PlanCatalog` bean with the same methods as `PlanProperties` (`limits`, `maxDevices`, `hasUnlimitedDevices`), served from an in-memory copy reloaded after every edit and every 60 seconds, replaces every `PlanProperties` call site, with no other behaviour change. Theja Admin `GET /admin/v1/plans` and `PUT /admin/v1/plans/{code}` (staff OWNER, step-up, audited `plan.update` with before and after).
- **Prices.** A `plan_prices` collection (plan, region, period, currency, amount in minor units, per seat for Business, `razorpayPlanId`, active). Theja Admin (OWNER, FINANCE, step-up) lists prices, creates one through the Razorpay Plans API, lists unlinked Razorpay plans and links one, and deactivates one; all audited. The newest active price for (plan, region, period) wins. Public `GET /v1/plans?region=` (no token, cached 5 minutes) with US as the fallback region. `GET /admin/v1/plans/coverage` shows missing prices.
- **Personal checkout (desktop and web).** `POST /v1/billing/razorpay/subscriptions`, `/verify`, `/cancel`, `/change`, and `GET /v1/billing/subscription`. One active paid subscription per user from any source (409 `/problems/already-subscribed`).
- **Business checkout (quantity = seats).** `POST /v1/business/billing/subscription`, `/verify`, `/seats`, `/change`, `/cancel` and `GET /v1/business/billing` (Owner and Billing). Activation applies the plan and seats to the Business and every member's `planCode`, through the same code as the admin plan change.
- **Webhooks and status.** `POST /v1/webhooks/razorpay`: signature on the raw body, events stored by `X-Razorpay-Event-Id` in `billing_events` (duplicates do nothing), then processed; always 200 after a valid signature. Collections `subscriptions` and `payments`. Events move subscriptions between CREATED, ACTIVE, PENDING, HALTED, CANCELLED and COMPLETED; Businesses between ACTIVE, GRACE (no effect) and RESTRICTED (every member gets business-free limits until a successful charge; nothing is deleted). Deleting a user account or a Business cancels its subscription at once; a failed cancel is retried by the hourly job and never stops the delete. A new checkout replaces a HALTED subscription by cancelling it first. An hourly job ends cancelled plans whose paid period has passed and retries failed cancels. Emails from the existing templates (plan-activated, plan-changed, payment-receipt, payment-failed, subscription-cancelled, back-to-free).
- **Config.** `app.razorpay.key-id`, `key-secret`, `webhook-secret`, `base-url`; the first three required under `prod` and `test`. `/v1/plans` and `/v1/webhooks/razorpay` become public paths.
- **Docs.** `CLAUDE.md` and `docs/design.md` gain only these parts; `docs/openapi.yaml` regenerated.

The `subscriptions` collection in `docs/design.md` changes shape (`ownerType`, `ownerId` instead of `userId`; no data exists yet, so nothing migrates).

## Capabilities

### New Capabilities
- `plan-catalog`: plans stored in the database, their seeding, the in-memory catalog and its reload, Theja Admin plan edits, regional prices linked to Razorpay plans, the public plan list and price coverage.
- `razorpay-billing`: Personal and Business Razorpay subscriptions (checkout, verify, change, cancel, seats), webhook handling, subscription and Business statuses and their effects, the expiry job, billing emails and Razorpay settings.

### Modified Capabilities
(none: the existing specs' requirements are unchanged; the new public paths and required settings belong to `razorpay-billing` and `plan-catalog`.)

## Impact

- **New code:** `billing` package (Razorpay client over `WebClient`, subscriptions, payments, billing events, webhook, job, controllers, DTOs, mappers); `PlanCatalog`, `Plan` and `PlanPrice` documents and admin plan and price endpoints.
- **Changed code:** account deletion and `BusinessService.deleteBusiness` call the immediate cancel; every `PlanProperties` call site (`LicenseService`, `LicenseMapper`, `EmailNotificationListener`, `WorkspaceService`, `BusinessService`, `BusinessMapper`, `UserService`, `UserMapper`, `DailyStatsService`, `AdminBusinessService`, `LinkedAccountService`, `DeviceService`) switches to `PlanCatalog`; the admin plan change's "Business plus members" update moves into `BusinessService` so billing reuses it; `BusinessService.limits` and the members' `planCode` follow RESTRICTED; `ErrorCode` (`already-subscribed`, `invalid-payment-signature`, `payment-provider-error`, `no-price`, `no-subscription`, `plan-not-found`); `SmtpEmailSender` and `EmailSender` gain the six billing emails; `RequiredProductionSettings`; `application.yaml` (`app.razorpay`, public paths).
- **No new dependencies.** Tests stub Razorpay with a small in-process HTTP server (the JDK's `com.sun.net.httpserver`), so the real `WebClient` calls and request bodies are checked; the real Razorpay API is never called.
- **APIs:** new public `/v1/plans`, `/v1/webhooks/razorpay`; new `/v1/billing/**`, `/v1/business/billing/**`, `/admin/v1/plans/**`, `/admin/v1/razorpay/plans`. Existing responses unchanged.
- **Secrets:** `APP_RAZORPAY_KEY_SECRET` and `APP_RAZORPAY_WEBHOOK_SECRET` (runtime only), `APP_RAZORPAY_KEY_ID` (not secret); three rows in the `CLAUDE.md` secrets table.
