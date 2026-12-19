# Tasks

After each group, check it compiles (`./mvnw -q compile`, no Docker). Writing tests and running test suites wait until you ask (group 7). Do not commit or push.

## 1. Plans in the database

- [x] 1.1 `billing/Plan` document (collection `plans`), `billing/PlanCatalog` (seed missing codes from `app.plans` at startup, never overwrite; in-memory copy; `limits`, `maxDevices`, `hasUnlimitedDevices`; reload every 60 seconds and after an edit; startup fails if loading fails).
- [x] 1.2 Swap `PlanProperties` for `PlanCatalog` at every call site (`LicenseService`, `LicenseMapper`, `EmailNotificationListener`, `WorkspaceService`, `BusinessService`, `BusinessMapper`, `UserService`, `UserMapper`, `DailyStatsService`, `AdminBusinessService`, `LinkedAccountService`, `DeviceService`), changing only the injected type.
- [x] 1.3 `GET /admin/v1/plans` (every role) and `PUT /admin/v1/plans/{code}` (OWNER, step-up; before and after; audit `plan.update`; 404 `/problems/plan-not-found`), with DTOs, a mapper and OpenAPI annotations.

## 2. Prices and the Razorpay client

- [x] 2.1 `RazorpayProperties` (`app.razorpay.*`, no secrets in `toString`), the config in `application.yaml`, `RequiredProductionSettings` rows, and `RazorpayClient` over `WebClient` (plans create, list and fetch; subscriptions create, fetch, update and cancel with `cancel_at_cycle_end` either way; Razorpay errors become 502 `/problems/payment-provider-error`). New `ErrorCode` values.
- [x] 2.2 `billing/PlanPrice` (collection `plan_prices` with its index) and the admin price endpoints (OWNER and FINANCE, step-up, audited): list, create through Razorpay, list unlinked Razorpay plans, link, and deactivate. Free plans are refused.
- [x] 2.3 Public `GET /v1/plans?region=`: US fallback, null when missing, `Cache-Control: public, max-age=300`, added to public paths. `GET /admin/v1/plans/coverage`.

## 3. Personal checkout

- [x] 3.1 `billing/Subscription` and `billing/Payment` documents with their indexes (including `planEndedAt` and `cancelRetryAt`). `BusinessService.applyPlan` extracted from the admin plan change, which then calls it with unchanged behaviour.
- [x] 3.2 `POST /v1/billing/razorpay/subscriptions`:
  - Personal users only.
  - Price lookup with US fallback.
  - 409 already-subscribed (with `source`) for ACTIVE or PENDING; a HALTED one is cancelled at once first.
  - Rate limit.
  - Razorpay body and notes; stored as CREATED.
  - Returns the Checkout values.
- [x] 3.3 `POST /v1/billing/razorpay/verify`:
  - Constant-time signature check.
  - Fetch `current_end` from Razorpay.
  - Conditional activation and plan applied.
  - Publish the plan-activated email event.
- [x] 3.4 `POST /v1/billing/razorpay/cancel` (at cycle end; immediate for HALTED) and `/change` (upgrade now, downgrade at cycle end), and `GET /v1/billing/subscription`.

## 4. Business checkout and seats

- [x] 4.1 `POST /v1/business/billing/subscription` (OWNER, BILLING; seats at least those in use; quantity = seats; HALTED replaced like Personal; rate limit) and `/verify` (activation applies plan and seats through `applyPlan`).
- [x] 4.2 `POST /v1/business/billing/seats` (increase now and applied, decrease at cycle end, never below seats in use; audited `seats.add`, `seats.remove`), `/change`, `/cancel`, and `GET /v1/business/billing` with the latest payments.
- [x] 4.3 RESTRICTED: members get `business-free` limits through `planCode` while the Business keeps its plan and seats. `BusinessService.limits` and joining follow it; back to ACTIVE restores members.

## 5. Webhooks, statuses, deletion, job and emails

- [x] 5.1 `POST /v1/webhooks/razorpay` (raw bytes, signature, `billing_events` by event id, duplicate = 200, process, `processedAt` or `error`, always 200 after a valid signature); add it to public paths.
- [x] 5.2 Event effects:
  - `subscription.activated` and `subscription.charged`: ACTIVE, payment stored, Business back to ACTIVE.
  - `subscription.pending`: PENDING, Business GRACE.
  - `subscription.halted`: HALTED; Personal goes to free, Business to RESTRICTED.
  - `subscription.cancelled` and `subscription.completed`: the plan ends at period end.
  - `subscription.updated`: plan, seats and period from the payload.
  - `payment.failed`: stored only.
- [x] 5.3 `SubscriptionService.cancelForDeletion(ownerType, ownerId)`:
  - Immediate cancel of CREATED, ACTIVE, PENDING or HALTED subscriptions; they become CANCELLED.
  - A failure sets `cancelRetryAt`; the method never fails.
  - Called from account deletion before the tombstone (covers the admin delete) and from `BusinessService.deleteBusiness` before the tombstone.
- [x] 5.4 `SubscriptionExpiryJob` (hourly):
  - Ends CANCELLED or COMPLETED plans past `currentPeriodEnd` with `planEndedAt` null (deleted owners skipped).
  - Retries cancels with `cancelRetryAt` set ("already cancelled" counts as done).
- [x] 5.5 `BillingEmailEvent` and the listener; six `EmailSender` methods in the SMTP, logging and capturing senders, filling the existing templates (amounts with currency, IST dates, Business recipients billing email else Owner). No email for deletion cancels.

## 6. Docs

- [x] 6.1 `CLAUDE.md` and `docs/design.md`: only the parts this change adds (plans in the database, prices, channels, checkout, webhook rules, statuses, deletion cancels, config, three secrets rows, the new `subscriptions` shape, and the Razorpay subscription line with quantity = seats in Payments).

## 7. Tests and checks (only when you ask)

- [ ] 7.1 Stub Razorpay with test helper `FakeRazorpay` (JDK `HttpServer` on a random port, records requests, canned answers) and its `@DynamicPropertySource` wiring.
- [ ] 7.2 Plans tests:
  - Plans seed once and are never overwritten.
  - The catalog reloads after an edit and picks up direct database changes.
  - Admin edit: role, step-up, before/after audit.
  - A raised limit shows in the next license.
- [ ] 7.3 Prices tests:
  - Create checks the Razorpay body; a Razorpay error gives 502 and stores nothing.
  - Link; deactivate; the newest price wins.
  - Region fallback to US, and null when missing.
  - Coverage.
  - The prod startup check names a missing Razorpay setting.
- [ ] 7.4 Personal checkout tests:
  - Already-subscribed 409; a HALTED subscription is cancelled first.
  - Plan id, total count and notes.
  - Verify with a good and a bad signature; verify and webhook in either order act once.
  - Cancel (including HALTED) and change.
  - A Business user is refused.
- [ ] 7.5 Business tests:
  - Seats below usage refused; quantity = seats.
  - Activation updates the Business and every member.
  - Seat increase now, decrease at cycle end.
  - Owner and Billing allowed; Admin and members 403.
- [ ] 7.6 Webhook and job tests:
  - Bad signature 400; duplicate ignored.
  - Each event's effect: ACTIVE; PENDING → GRACE; HALTED → RESTRICTED or free; cancelled at period end; charge after halt.
  - The hourly job: expired plans end, failed cancels retried.
  - Deleting a user and a Business cancels at once, and a failed cancel doesn't stop the delete.
  - Billing emails render with no `${` left.
- [ ] 7.7 Run `OpenApiDocTests` (commit the regenerated `docs/openapi.yaml`, checking the diff only adds), then `./mvnw verify -Dapp.dev-tools.enabled=false`, and report the counts.
