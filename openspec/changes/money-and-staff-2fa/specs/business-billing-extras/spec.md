# Spec Delta

## Purpose
What a Business's Owner and Billing members can see and ask for on their billing page beyond the subscription itself: invoice links, a link to update the payment method, and refund requests.

## ADDED Requirements

### Requirement: Billing page details
`GET /v1/business/billing` (OWNER, BILLING) SHALL also return the Business's `billingEmail` and `gstin`, an `updatePaymentUrl` (Razorpay's link for the subscription while it is ACTIVE or PENDING, else null) and, on each payment, its `id` and `invoiceUrl` (null when unknown).

#### Scenario: A failing card
- **WHEN** the Business's Razorpay subscription is PENDING
- **THEN** `updatePaymentUrl` is the subscription's Razorpay link

#### Scenario: Charges stopped
- **WHEN** the subscription is HALTED, cancelled or missing
- **THEN** `updatePaymentUrl` is null

### Requirement: Invoice link of a charge
When a charge with a Razorpay invoice is recorded, its invoice link SHALL be fetched and stored. A failure SHALL NOT lose or delay storing the payment, and an hourly job SHALL fill missing links of charges from the last 30 days.

#### Scenario: Razorpay can't be reached for the invoice
- **WHEN** a charge arrives and the invoice call fails
- **THEN** the payment is stored without a link, its receipt is still emailed, and a later hourly run stores the link

### Requirement: Refund request
`POST /v1/business/billing/refund-request` `{paymentId, reason}` (OWNER, BILLING; reason 10 to 500 characters) SHALL email Theja support with the Business, the payment and the requester, be audited `refund.request`, and answer 202. It SHALL NOT call Razorpay. At most 5 per day per Business.

#### Scenario: No support address
- **WHEN** no support email is configured
- **THEN** the response is 503 `/problems/email-unavailable` and nothing is audited

#### Scenario: Another Business's payment
- **WHEN** the payment is unknown or belongs to someone else
- **THEN** the response is 404 `/problems/payment-not-found`
