# Spec Delta

## Purpose
Theja staff's view of money: subscriptions, payments and webhook events of every owner, refunds of Razorpay payments, retries of failed events, and the revenue figures of the dashboard and analytics.

## ADDED Requirements

### Requirement: Subscription and payment lists
Every staff role SHALL be able to page through subscriptions of every source (filters source, status, owner type, owner id) and payments (filters owner type, owner id, status, from, to), newest first, each with the owner's name and email; payments also show the invoice link, method and refunded total. Unpaid checkouts SHALL be listed only when asked for with `status=CREATED`.

#### Scenario: Payments as CSV
- **WHEN** an OWNER or FINANCE member asks for `GET /admin/v1/payments.csv`
- **THEN** the rows matching the filters are returned and the export is audited `payments.export`; other roles get 403 `/problems/admin-role-required`

### Requirement: Refunds
`POST /admin/v1/payments/{id}/refund` `{amount?, reason, totpCode}` (OWNER, FINANCE, step-up) SHALL refund a captured Razorpay payment, fully (no amount: whatever is left) or partly in whole rupees, never more than what is left. It SHALL be stored with who and why, audited `payment.refund`, and SHALL NOT cancel the subscription.

#### Scenario: More than what is left
- **WHEN** the amount is zero, negative, not whole rupees, or above the payment minus earlier refunds
- **THEN** the response is 400 with an error on `amount` and Razorpay is not called

#### Scenario: Razorpay refuses
- **WHEN** Razorpay refuses or can't be reached
- **THEN** the response is 502 `/problems/payment-provider-error` and no refund is stored or audited

#### Scenario: Store payment
- **WHEN** the payment belongs to a RevenueCat subscription
- **THEN** the response is 409 `/problems/store-refund-only`

#### Scenario: Not refundable
- **WHEN** the payment was not captured or is already fully refunded
- **THEN** the response is 409 `/problems/payment-not-refundable`

### Requirement: Refund results
`refund.processed` and `refund.failed` webhooks SHALL set the refund's status once; the first `refund.processed` SHALL email the payer (the Business's billing email, else its Owner, or the Personal user). A failed refund SHALL no longer count as refunded. A refund made in the Razorpay dashboard SHALL be recorded too.

#### Scenario: Repeated webhook
- **WHEN** `refund.processed` arrives twice for the same refund
- **THEN** one email is sent

### Requirement: Billing events
Every role SHALL be able to list webhook events with their result; the raw payload SHALL be shown only to OWNER and FINANCE. Those two SHALL be able to retry an event that has not been processed, audited `billing-event.retry`; a processed event SHALL be refused with 409 `/problems/billing-event-processed`.

#### Scenario: Retry succeeds
- **WHEN** a failed event is retried and processing works
- **THEN** it is marked processed, its error is cleared and its effects apply once

### Requirement: Revenue figures
MRR SHALL be the ACTIVE Razorpay subscriptions in INR, yearly ones divided by 12, in paise; store and complimentary subscriptions add nothing. Overdue SHALL be the Businesses in GRACE or RESTRICTED. The dashboard, `overview`, `businesses` and `revenue` SHALL show these to OWNER and FINANCE and null to other roles, in the existing response shapes.

#### Scenario: Yearly Business
- **WHEN** a Business pays yearly for 5 seats
- **THEN** its share of MRR is the yearly seat price times 5, divided by 12

#### Scenario: Support opens analytics
- **WHEN** a SUPPORT or VIEWER member opens a tab with money figures
- **THEN** those figures are null
