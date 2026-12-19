# Spec Delta

## Purpose
Personal users who buy Plus or Pro in the App Store or Google Play (through RevenueCat) get that plan on every device, with one paid plan per user whichever channel sold it.

## ADDED Requirements

### Requirement: RevenueCat webhook
`POST /v1/webhooks/revenuecat` SHALL need no token and SHALL compare the `Authorization` header with `app.revenuecat.webhook-auth` in constant time before reading the body; a missing or wrong header SHALL be 401 and store nothing. The event SHALL be stored once in `billing_events` with `_id` = `event.id` and source REVENUECAT; a repeated id SHALL be 200 and do nothing. Events of type TEST, and of environment SANDBOX unless `app.revenuecat.allow-sandbox`, SHALL be stored and otherwise ignored. After a good header the answer SHALL always be 200; a processing error SHALL be saved on the stored event.

#### Scenario: Wrong authorization
- **WHEN** the webhook arrives with a different `Authorization` value
- **THEN** the answer is 401 and no event is stored

#### Scenario: Repeated event
- **WHEN** an event id that is already stored arrives again
- **THEN** the answer is 200 and nothing is refreshed or emailed

#### Scenario: Sandbox event in production
- **WHEN** `allow-sandbox` is false and an event has environment SANDBOX
- **THEN** it is stored, nothing else happens, and the answer is 200

### Requirement: Users refreshed by an event
The users to refresh SHALL be `app_user_id`, plus every id in `transferred_from` and `transferred_to` for TRANSFER. Ids starting with `$RCAnonymousID`, ids that are no user, deleted users and Business users SHALL be skipped. Each user SHALL be refreshed from the RevenueCat API; the event body SHALL never decide the plan.

#### Scenario: Transfer
- **WHEN** a TRANSFER moves a purchase from user A to user B
- **THEN** both A and B are refreshed, so A loses and B gains the plan

### Requirement: Refresh from RevenueCat
A refresh SHALL list the customer's subscriptions from RevenueCat API v2 (`GET /v2/projects/{project_id}/customers/{user_id}/subscriptions`, Bearer secret key; production only unless `allow-sandbox`); a 404 SHALL mean no subscriptions. Subscriptions that give access SHALL be mapped through `app.revenuecat.entitlements` (entitlement lookup key → plan code), the highest tier winning. The user's single REVENUECAT subscription document SHALL hold plan, store (APP_STORE, PLAY_STORE...), product, period end, status (ACTIVE; BILLING_ISSUE while the store retries or after a BILLING_ISSUE event until a RENEWAL; EXPIRED when nothing gives access), whether it renews (never after a CANCELLATION event) and the management URL. A failed API call SHALL fail the refresh without changing any plan.

#### Scenario: Purchase
- **WHEN** RevenueCat shows an active subscription with entitlement lookup key mapped to `pro`
- **THEN** the user's REVENUECAT subscription is ACTIVE with plan `pro` and the user's plan becomes `pro`

#### Scenario: RevenueCat down
- **WHEN** the RevenueCat API answers 500 during a refresh
- **THEN** the user's plan and subscription are unchanged; the webhook stores the error, the sync answers 502

### Requirement: One paid source per user
A Personal user's plan SHALL be the highest of their Razorpay subscription that is ACTIVE or PENDING and their RevenueCat subscription that is ACTIVE or BILLING_ISSUE, else `free`; every change of either SHALL apply it through the same user plan update, which licenses and limits read.

#### Scenario: Store plan outranks web plan
- **WHEN** a user has an ACTIVE Razorpay `plus` and buys `pro` in the store
- **THEN** their plan is `pro`, and stays `plus` after the store subscription expires

### Requirement: App sync
`POST /v1/billing/revenuecat/sync` SHALL refresh the caller (Personal users only, else 403 `/problems/personal-only`; 20 per hour, else 429) and answer like `GET /v1/billing/subscription` (204 when none). A RevenueCat failure SHALL be 502 `/problems/payment-provider-error`.

#### Scenario: After a purchase
- **WHEN** the app calls sync right after a purchase
- **THEN** the answer shows the REVENUECAT subscription and the user's plan already changed

### Requirement: Store emails
Each stored event SHALL send at most one email, from the existing templates: INITIAL_PURCHASE plan-activated; a refresh that moves the subscription from one paid plan to another plan-changed; CANCELLATION subscription-cancelled (still active until the period end), or back-to-free for a refund (`cancel_reason` CUSTOMER_SUPPORT) when the user ends on free; BILLING_ISSUE store-billing-issue (grace end from the event); EXPIRATION back-to-free when the user ends on free. No receipt is sent.

#### Scenario: Expiry while a web plan pays
- **WHEN** the store subscription expires and the user still has an ACTIVE Razorpay plan
- **THEN** no back-to-free email is sent

### Requirement: RevenueCat elsewhere
`GET /v1/billing/subscription` SHALL show a RevenueCat subscription (source, store, period end, renewal, management URL) unless it is EXPIRED. A Personal Razorpay checkout SHALL be 409 `/problems/store-subscription-active` while the user's RevenueCat subscription is ACTIVE. The hourly job SHALL refresh RevenueCat subscriptions that are not EXPIRED and whose period end passed (a failure is logged and retried next hour). Razorpay cancel, change, deletion cancel and retries SHALL never touch RevenueCat subscriptions. Account deletion SHALL go ahead; when a RevenueCat subscription still renews the answer SHALL be 200 `{storeSubscriptionActive: true}` (else 204) and the account-deleted email SHALL say "Cancel your subscription in the App Store / Google Play to stop being charged." Theja Admin user detail SHALL show the RevenueCat subscription read-only (provider, store, plan, status, period end), with no admin actions.

#### Scenario: Web checkout with a store plan
- **WHEN** a user with an ACTIVE RevenueCat subscription starts a Razorpay checkout
- **THEN** the answer is 409 `/problems/store-subscription-active`

#### Scenario: Delete with a store subscription
- **WHEN** a user whose store subscription renews deletes their account
- **THEN** the account is deleted and the answer is 200 with `storeSubscriptionActive: true`

### Requirement: RevenueCat settings
`app.revenuecat.secret-key`, `project-id` and `webhook-auth` SHALL come from the environment (`APP_REVENUECAT_SECRET_KEY`, `APP_REVENUECAT_PROJECT_ID`, `APP_REVENUECAT_WEBHOOK_AUTH`), be empty in `application.yaml` and be required under `prod` and `test`; `allow-sandbox` SHALL default to false; `entitlements` SHALL default to `personal_plus` → `plus`, `personal_pro` → `pro`.

#### Scenario: Missing secret in prod
- **WHEN** the server starts under `prod` without `APP_REVENUECAT_WEBHOOK_AUTH`
- **THEN** startup fails naming it
