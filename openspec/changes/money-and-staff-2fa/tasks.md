# Tasks

Compile after each group (`./mvnw -q test-compile`). No commit or push.

## 1. Business console billing

- [x] 1.1 `RazorpayClient.fetchInvoice` and `refundPayment`; `Payment.invoiceUrl`, `Subscription.shortUrl` stored at checkout; verify by the billing tests' recorded requests.
- [x] 1.2 Invoice link stored after a charge and filled by the hourly job; verify with a test where the invoice call first fails.
- [x] 1.3 New fields of `GET /v1/business/billing`; verify in `BusinessBillingTests`.
- [x] 1.4 `POST /v1/business/billing/refund-request` with its template, event and audit; verify in a test (202, 404, 503).

## 2. Refunds and the money API

- [x] 2.1 `Refund` document, `RefundService` (create, webhook results, email); verify with refund tests (full, partial, too much, refused, webhook twice, dashboard refund).
- [x] 2.2 `AdminBillingController` and `AdminBillingService`: subscriptions, payments, CSV, refund, refunds of a payment; verify roles and audit in tests.
- [x] 2.3 Billing events list and retry, sharing the hourly retry's code; verify with a failed event.
- [x] 2.4 Revenue figures in dashboard and analytics; verify with a yearly Business and a Personal monthly subscription.

## 3. Optional staff two-step

- [x] 3.1 `require-totp`, CHOOSE and skip-totp, secret kept on the pending sign-in; verify skip, enrol and that a TOTP sign-in can't be skipped.
- [x] 3.2 Step-up by email code; verify accepted without and refused with an authenticator, and single use.
- [x] 3.3 `/admin/v1/me/security` and `/admin/v1/me/totp`; verify add, replace, remove.
- [x] 3.4 Owner reset with email; `totpEnabled` in staff answers; verify sessions end.

## 4. Billing details, docs and checks

- [x] 4.1 Check the Theja Admin Business update covers GSTIN, billing email, legal name and address with a reason and audit; report gaps.
- [x] 4.2 `CLAUDE.md` and `docs/design.md`: only the lines this change makes wrong or incomplete.
- [x] 4.3 Run the new, admin and billing test classes, then the full suite once.
