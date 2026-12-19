# Spec Delta

## Purpose
Personal users on desktop and web, and every Business, pay through Razorpay subscriptions; the server applies plans and seats from verified payments and webhooks, and keeps Business status in step with payment.

## ADDED Requirements

### Requirement: Channels
Razorpay SHALL sell every Business plan and the Personal plans `plus` and `pro` on macOS, Windows and the web. Store purchases (Personal, phones) are not handled by this capability. The server SHALL never sync store prices.

#### Scenario: Business plan only through Razorpay
- **WHEN** a Business Owner starts a checkout for `business-plus`
- **THEN** a Razorpay subscription is created

### Requirement: Personal checkout
`POST /v1/billing/razorpay/subscriptions {planCode: plus|pro, period, region}` (Personal users only) SHALL pick the newest active price for the region, else `US` (404 `/problems/no-price` when neither exists); SHALL refuse with 409 `/problems/already-subscribed` (with `source`) when the user has an ACTIVE or PENDING subscription from any source; when the user's only live subscription is HALTED, SHALL first cancel it at once through Razorpay and then go ahead (if that cancel fails, the checkout fails with 502 `/problems/payment-provider-error`); SHALL create a Razorpay subscription with that plan id, `total_count` 120 for monthly or 10 for yearly, `customer_notify` 1 and notes `userId`, `planCode`, `period`, `region`; SHALL store it as CREATED; and SHALL return `subscriptionId`, `keyId`, `amount`, `currency` and `planName` for Razorpay Checkout. A Business user SHALL get 403 `/problems/personal-only`. Checkouts SHALL be limited to 10 per hour per user (429 `/problems/rate-limited`).

#### Scenario: Subscription created
- **WHEN** a Free Personal user posts `{planCode: plus, period: MONTHLY, region: IN}`
- **THEN** Razorpay receives the `plus` IN monthly plan id with total count 120 and the notes, and the response has the Razorpay subscription id and the key id

#### Scenario: Already subscribed
- **WHEN** a user with an ACTIVE subscription starts another checkout
- **THEN** the response is 409 `/problems/already-subscribed` with `source: RAZORPAY`

#### Scenario: Halted subscription is replaced
- **WHEN** a user whose only subscription is HALTED starts a checkout
- **THEN** Razorpay gets a cancel for the halted one with `cancel_at_cycle_end` 0, it becomes CANCELLED, and the new subscription is created

### Requirement: Payment verification
`POST /v1/billing/razorpay/verify {razorpayPaymentId, razorpaySubscriptionId, razorpaySignature}` SHALL accept only a signature equal to HMAC-SHA256 of `payment_id|subscription_id` with the key secret, compared in constant time; otherwise 400 `/problems/invalid-payment-signature`. A valid call SHALL mark the caller's subscription ACTIVE and apply its plan at once. Verification and the activation webhook SHALL be idempotent: whichever comes second changes nothing and sends no second email.

#### Scenario: Good signature
- **WHEN** the app posts a correctly signed payment for its CREATED subscription
- **THEN** the subscription is ACTIVE and the user's plan is `plus` in the next license

#### Scenario: Bad signature
- **WHEN** the signature does not match
- **THEN** the response is 400 `/problems/invalid-payment-signature` and nothing changes

#### Scenario: Webhook after verify
- **WHEN** `subscription.activated` arrives for a subscription already verified
- **THEN** nothing changes and no second plan-activated email is sent

### Requirement: Personal cancel, change and status
`POST /v1/billing/razorpay/cancel` SHALL cancel the caller's subscription at cycle end through Razorpay; the plan stays until `currentPeriodEnd` and `cancelAtPeriodEnd` becomes true. `POST /v1/billing/razorpay/change {planCode, period}` SHALL update the Razorpay subscription to the new plan id, now for an upgrade and at cycle end for a downgrade. `GET /v1/billing/subscription` SHALL return the caller's current subscription (`source`, `planCode`, `period`, `status`, `currentPeriodEnd`, `cancelAtPeriodEnd`) or 204 when none. Cancel SHALL also work on a HALTED subscription, and then cancels it at once (its plan has already ended). Without a subscription, cancel and change SHALL be 404 `/problems/no-subscription`.

#### Scenario: Cancel keeps the plan to period end
- **WHEN** an ACTIVE subscriber cancels
- **THEN** Razorpay gets a cancel at cycle end, the user stays on the plan, and the status shows `cancelAtPeriodEnd: true`

#### Scenario: Upgrade now, downgrade later
- **WHEN** a Plus subscriber changes to `pro`, and a Pro subscriber changes to `plus`
- **THEN** Razorpay gets the new plan id with `schedule_change_at: now` and `cycle_end` respectively

### Requirement: Business checkout with seats
`POST /v1/business/billing/subscription {planCode: business-plus|business-pro, period, seats}` (Business OWNER or BILLING; others 403 `/problems/business-role-required`) SHALL refuse seats below the seats in use (409 `/problems/not-enough-seats`), pick the price like Personal checkout and create the Razorpay subscription with `quantity` = seats and notes with `businessId`. `POST /v1/business/billing/verify` SHALL work like Personal verify. Business checkouts SHALL be limited to 10 per hour per Business. On activation the Business plan and seats and every member's `planCode` SHALL change together, as an admin plan change does.

#### Scenario: Quantity is seats
- **WHEN** an Owner subscribes to `business-pro` with 12 seats
- **THEN** Razorpay receives quantity 12

#### Scenario: Activation updates all members
- **WHEN** the Business subscription is verified
- **THEN** the Business has the new plan and 12 seats and every member's next license carries `business-pro`

#### Scenario: Admin can't pay
- **WHEN** a Business ADMIN or plain member starts a Business checkout
- **THEN** the response is 403 `/problems/business-role-required`

### Requirement: Business seats, change, cancel and view
`POST /v1/business/billing/seats {seats}` SHALL apply an increase now (Razorpay quantity update, `schedule_change_at: now`) and a decrease at cycle end (`cycle_end`), never below seats in use (409 `/problems/not-enough-seats`), audited `seats.add` or `seats.remove`. `POST /v1/business/billing/change` and `/cancel` SHALL work like Personal, and a Business checkout SHALL replace a HALTED subscription the same way. `GET /v1/business/billing` SHALL return plan, period, seats, status, `currentPeriodEnd`, `cancelAtPeriodEnd` and the latest payments (date, amount, currency, status, Razorpay invoice id if any). All for OWNER and BILLING only.

#### Scenario: Seat increase now, decrease at cycle end
- **WHEN** an Owner raises seats from 10 to 15, and later lowers them to 12
- **THEN** the Business has 15 seats at once; the lowering is sent with `cycle_end` and the Business keeps 15 until Razorpay reports the update

### Requirement: Razorpay webhooks
`POST /v1/webhooks/razorpay` SHALL need no token, SHALL verify `X-Razorpay-Signature` as HMAC-SHA256 of the raw request bytes with the webhook secret (400 when it does not match), SHALL store the event by `X-Razorpay-Event-Id` (a repeated id returns 200 and does nothing else), then process it and record `processedAt` or the error. After a valid signature the response SHALL be 200 even when processing fails.

#### Scenario: Bad signature
- **WHEN** the body was altered after signing
- **THEN** the response is 400 and no event is stored

#### Scenario: Duplicate event
- **WHEN** the same event id arrives twice
- **THEN** the second gets 200 and changes nothing

### Requirement: Subscription statuses and their effects
Webhook events SHALL have these effects:
- `subscription.activated` and `subscription.charged`: ACTIVE, plan applied, `currentPeriodEnd` updated, payment stored, receipt email. For a Business in GRACE or RESTRICTED, back to ACTIVE with its plan's limits.
- `subscription.pending` (a charge failed and Razorpay retries): PENDING; a Personal user keeps the plan; a Business becomes GRACE, which changes nothing for members; payment-failed email.
- `subscription.halted` (retries exhausted): HALTED; a Personal user goes back to `free`; a Business becomes RESTRICTED: every member gets `business-free` limits, Business plan and seats are kept for when payment resumes, and nothing is deleted.
- `subscription.cancelled` and `subscription.completed`: CANCELLED or COMPLETED; at the end of the paid period a Personal user goes back to `free` and a Business to `business-free`.
- `subscription.updated`: plan, seats and period taken from the payload.
- `payment.failed`: stored only.

#### Scenario: Pending Business
- **WHEN** `subscription.pending` arrives for a Business subscription
- **THEN** the Business status is GRACE and members' licenses keep its plan

#### Scenario: Halted Business
- **WHEN** `subscription.halted` arrives for a Business subscription
- **THEN** the Business status is RESTRICTED and members' next licenses carry `business-free` limits, with no workspace or linked account deleted

#### Scenario: Charge after halt
- **WHEN** `subscription.charged` arrives for a RESTRICTED Business
- **THEN** the Business is ACTIVE and members get its plan again

#### Scenario: Cancelled ends at period end
- **WHEN** `subscription.cancelled` arrives while `currentPeriodEnd` is in the future
- **THEN** the plan stays until then and ends afterwards

### Requirement: Deleting an owner cancels its subscription
When a user account is deleted (by the user or by Theja Admin) or a Business is deleted, the service SHALL cancel each of its CREATED, ACTIVE, PENDING or HALTED Razorpay subscriptions at once (`cancel_at_cycle_end` 0) and mark it CANCELLED. When the Razorpay call fails, the subscription SHALL be marked for a retry and the deletion SHALL still complete. No billing email is sent for these cancels.

#### Scenario: Business deleted with an active subscription
- **WHEN** Theja Admin deletes a Business whose subscription is ACTIVE
- **THEN** Razorpay gets a cancel with `cancel_at_cycle_end` 0, the subscription is CANCELLED, and the Business is DELETED

#### Scenario: Razorpay unreachable during an account deletion
- **WHEN** a user with an ACTIVE subscription deletes their account and the Razorpay cancel fails
- **THEN** the account is deleted, the subscription is marked for retry, and the next hourly run cancels it

### Requirement: Expired cancelled plans end hourly
An hourly job SHALL end the plan of every CANCELLED subscription whose `currentPeriodEnd` has passed and whose owner still has the paid plan, as the cancelled webhook would, and SHALL retry every cancel marked for retry until Razorpay accepts it.

#### Scenario: Missed webhook
- **WHEN** a CANCELLED subscription's period ended an hour ago and the user still has `pro`
- **THEN** after the job runs the user has `free` and gets the back-to-free email

### Requirement: Billing emails
The service SHALL send plan-activated, plan-changed, payment-receipt, payment-failed, subscription-cancelled and back-to-free from their templates, with amounts formatted with their currency and dates in IST, after the change is stored. Business emails SHALL go to the Business billing email, else the Owner. No sent email SHALL contain an unfilled `${` placeholder.

#### Scenario: Receipt
- **WHEN** `subscription.charged` stores a payment of 5000 INR
- **THEN** a payment-receipt email shows ₹50.00 and its dates in IST

### Requirement: Razorpay settings
The service SHALL read `app.razorpay.key-id` (also returned to Checkout), `key-secret`, `webhook-secret` and `base-url` (default `https://api.razorpay.com`) from configuration, the secrets only from the environment. Under profiles `prod` and `test`, startup SHALL fail naming any missing key id, key secret or webhook secret. Secrets SHALL never be logged. `/v1/plans` and `/v1/webhooks/razorpay` SHALL be public paths.

#### Scenario: Missing webhook secret in production
- **WHEN** the service starts with profile `prod` and no `APP_RAZORPAY_WEBHOOK_SECRET`
- **THEN** startup fails naming that setting
