# Design

## Context

See proposal.md for motivation. Constraints: WebFlux only, controllers make one service call, provider calls only through `RazorpayClient`, side-effect emails through events, smallest possible change to working classes.

## Goals / Non-Goals

**Goals:** reuse `SubscriptionService`, `WebhookService`, `StaffAccess`, `StaffAuditService`, `EmailCodeService` and the email templates; no change to existing response fields.

**Non-Goals:** UI, store refunds, cancelling a subscription with a refund, recording store payments, changing who may edit a Business's billing details.

## Decisions

- **Refunds in their own `RefundService`** (`billing`), not in the already large `SubscriptionService`. `WebhookService` sends `refund.*` events there and everything else where it goes today.
- **A refund is PENDING until its webhook**, whatever Razorpay's first answer says, so status and email have one source. Both the API call and the webhook upsert by `razorpayRefundId` (unique), so they can arrive in either order; `processedAt` is set by a conditional update, which decides the one email. A webhook for an unknown refund creates it, which covers dashboard refunds and a call that timed out after Razorpay accepted it.
- **No local reservation of the refund amount.** The step-up code works once, so a double click can't refund twice, and Razorpay itself refuses more than the payment.
- **Invoice link after the insert.** The payment is stored and the receipt sent first, then the link is fetched and set; the alternative (fetch first) would hold the payment behind a 10 second timeout.
- **`updatePaymentUrl` is stored** as `Subscription.shortUrl` when the subscription is created, rather than fetched on every page view.
- **Only unprocessed events can be retried.** Replaying a processed "activated" event could bring back an ended plan.
- **The new secret lives on the pending sign-in**, not on `Staff`, so a skipped or unfinished enrolment leaves nothing behind. Self-service uses the same collection with the id `enrol:<staffId>`, which gives it the same 5 minutes and 5 tries. Staff changes are conditional updates.
- **An authenticator counts only when the member is past INVITED**: earlier versions stored the secret at the email step, so an INVITED member may have one they never confirmed.
- **Emailed step-up codes** use `EmailCodeService` under their own prefix, so they never work for sign-in. `StaffAccess.stepUp` keeps its one error, 401 `step-up-required`; too many tries stays 429.
- **Money figures are hidden from SUPPORT and VIEWER** in analytics as they are on the dashboard, answering exactly as today.
- **Failed renewals** are Razorpay's `subscription.pending` events (one per failing charge cycle), since `payment.failed` also covers first-checkout attempts. Dashboard: last 30 days.
- **MRR over time** adds up, at each period's last day, the captured INR payments whose paid month or year covers that day (yearly ÷ 12). Refunds are not subtracted.
- **New and churned paid owners** come from every source's subscriptions: new = the owner's first one; churned = the owner's last plan ended and none is left.

## Risks / Trade-offs

- [An emailed code is weaker than an authenticator] → the user's assumption to confirm; `require-totp` turns it off for new sign-ins.
- [A refund call that times out may still have happened] → the webhook records it; staff should check the refund list before trying again.
- [Pro-rated seat charges add to historical MRR for the rest of their month] → the current `mrr` uses prices and seats, not payments.
- [Owners who churned and came back are not counted as churned] → plan end dates of reused subscription documents are not kept.

## Migration Plan

Deploy, then tick `refund.processed` and `refund.failed` on the Razorpay webhook. Rolling back leaves unused fields and the `refunds` collection.
