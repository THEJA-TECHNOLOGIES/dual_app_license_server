# Proposal

## Why

Payments and subscriptions are stored, but the Business console can't show an invoice, let a Business update a failing card or ask for a refund, and Theja staff have no way to see payments, refund one or replay a failed webhook. Staff are also forced to set up an authenticator at their first sign-in; they should choose, and be able to add, replace or remove it later.

## What Changes

- **Business console billing.** `GET /v1/business/billing` adds `billingEmail`, `gstin`, `updatePaymentUrl` and, per payment, `id` and `invoiceUrl`. `POST /v1/business/billing/refund-request` emails Theja support.
- **Invoice links.** The Razorpay invoice's `short_url` is stored on each charge; the hourly job fills the ones that failed.
- **Theja Admin money API.** Subscriptions, payments (with CSV), refunds, billing events with retry, and the revenue figures of the dashboard and analytics that were null.
- **Refunds.** New `refunds` collection, Razorpay refund call, `refund.processed` and `refund.failed` webhooks, the existing refund-processed email.
- **Optional staff two-step.** First sign-in offers an authenticator (`next: CHOOSE`) or skipping it. Staff without one confirm sensitive actions with an emailed code. Self-service add, replace and remove; an Owner can reset a colleague's. `app.admin.require-totp` (default false) keeps today's forced enrolment. **BREAKING** for the Theja Admin sign-in screen: `ENROLL` is now `CHOOSE` unless the setting is on.
- **Billing details.** No change: the existing Theja Admin Business update already covers legal name, GSTIN, address and billing email with a reason and audit.

## Capabilities

### New Capabilities
- `business-billing-extras`: what a Business's Owner and Billing members see and can ask for on their billing page beyond the subscription itself (invoice links, card update link, refund requests).
- `admin-money`: Theja staff's view of subscriptions, payments and billing events, refunds, event retries and revenue figures.
- `staff-two-step`: how Theja staff choose, use, replace, remove and reset an authenticator, and how sensitive actions are confirmed without one.

### Modified Capabilities
(none: no main spec covers these areas yet.)

## Impact

- **Code:** `billing` (Razorpay client, payments, subscriptions, webhooks, hourly job, new refunds), `admin` (sign-in, step-up, staff, dashboard, analytics, new money endpoints), `auth` (`EmailCodeService` gains a step-up code), `notification` (four emails), `ErrorCode`.
- **Data:** new collection `refunds`; new nullable fields `Payment.invoiceUrl`, `Subscription.shortUrl`, `Staff.totpEnrolledAt`, `StaffPendingSignIn.secretEnc`. Nothing to migrate.
- **Outside the code:** `refund.processed` and `refund.failed` must be ticked on the Razorpay webhook of each server.
- **No new dependencies or secrets.**
