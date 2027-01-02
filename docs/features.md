# Feature map

For each feature: what it does, the endpoints, the code, the main rules and the errors.
Request and response details are in Swagger UI (`/swagger-ui.html`). Error types are explained in
[testing.md](testing.md#problem-types). They are shortened here: `device-limit` means `/problems/device-limit`.

**Contents:**
[Sign-in](#sign-in) ·
[Devices](#devices) ·
[Licenses](#licenses) ·
[Linked accounts](#linked-accounts-and-sync) ·
[Personal plans](#personal-plans-and-app-lock) ·
[Business](#business) ·
[Workspaces](#workspaces) ·
[Console sign-in](#business-console-sign-in-and-2-step) ·
[Billing](#billing) ·
[Account deletion](#account-deletion) ·
[Data retention](#data-retention) ·
[Theja Admin](#theja-admin) ·
[Emails](#emails) ·
[Test accounts](#test-accounts) ·
[Site failures](#site-failure-reports-and-site-support)

## Sign-in

Users sign in with an email code, Google or Apple. Everyone needs an account, Free users too.

| Endpoint | What it does |
| --- | --- |
| `POST /v1/auth/email/start` | Emails a 6-digit code. `intent` is `SIGN_IN` or `SIGN_UP` |
| `POST /v1/auth/email/verify` | Checks the code, registers the device, returns tokens |
| `POST /v1/auth/oauth/google`, `/oauth/apple` | Sign in or sign up with an ID token |
| `POST /v1/auth/oauth/sign-up` | Creates the account offered after a social sign-in found none |
| `POST /v1/auth/complete` | Finishes a sign-in by removing another device |
| `POST /v1/auth/refresh` | Swaps a refresh token for a new pair |
| `POST /v1/auth/logout` | Signs out this device |
| `GET /v1/me`, `PATCH /v1/me` | Profile, plan and limits; change the display name |

**Code:** `auth/AuthController`, `AuthService`, `EmailCodeService`, `SocialTokenVerifier`, `SessionService`, `common/security/TokenService`

**Rules**
- Signing in never creates an account. Only an explicit sign-up does.
- A code lasts 10 minutes, works once and allows 5 wrong tries. A new code replaces the old one.
- A sign-up needs a display name of 1 to 80 characters. An invited Owner may leave it out: the name given at onboarding is used.
- Google and Apple need a verified email to create an account. They link to an existing account with the same verified email.
- With Google or Apple, a `SIGN_IN` with no account answers 404 with a `signUpToken` (10 minutes, single use).
- If the device limit is reached, the answer is 409 with the device list and a `pendingSignIn` token (5 minutes).
- The app can send Apple's `authorizationCode` as `appleAuthorizationCode` with an Apple sign-in or sign-up. The server swaps it
  for a refresh token and keeps it encrypted, only to revoke it on deletion. A failure is logged and the sign-in still works.
- One email can have a fixed code, for App Store and Play reviewers. See [testing.md](testing.md#app-store-and-play-review).

**Errors:** `account-not-found`, `account-exists`, `account-disabled`, `email-required`, `invalid-code`, `code-expired`,
`too-many-attempts`, `invalid-id-token`, `invalid-sign-up-token`, `invalid-pending-sign-in`, `invalid-refresh-token`,
`token-reused`, `email-unavailable`, `rate-limited`

## Devices

Each install of Dual App is a device. The plan sets how many may be active.

| Endpoint | What it does |
| --- | --- |
| `GET /v1/devices` | Active devices, oldest first |
| `DELETE /v1/devices/{id}` | Signs a device out and frees its place |

**Code:** `device/DeviceController`, `DeviceService`, `Device`

**Rules**
- The same `installId` signing in again reuses its device.
- A Business can set a smaller limit in its policy. The smaller number wins.
- Business console sessions (`WEB`) don't count.
- Lowering a limit signs nobody out. It only blocks new devices.
- A new device sends an email.
- One device removed from another device, at the device limit, by a Business admin or by Theja staff gets 403 `device-removed` at its next refresh or license call. The app then erases its accounts. Suspending or disabling a user is not a removal.

**Errors:** `device-limit`, `device-not-found`, `device-removed`

## Licenses

A signed token that tells the app what the plan allows, even offline.

| Endpoint | What it does |
| --- | --- |
| `POST /v1/licenses` | A license for the calling device |
| `GET /.well-known/jwks.json` | Public key to check it. No sign-in needed |

**Code:** `license/LicenseController`, `LicenseService`, `License`

**Rules**
- `exp` is the end of the paid period. Without one it is 7 days from now. `grace` is 7 days after `exp`.
- Plan and limits come from the database at that moment, not from the access token.
- Business members also get the policy.
- At most 60 per hour per device.

The claims are listed in [architecture.md](architecture.md#licenses).

**Errors:** `no-license-for-web`, `rate-limited`

## Linked accounts and sync

A linked account is one login inside Dual App, such as "Work WhatsApp". The server stores its name, type and
encrypted phone number or username. It never stores passwords, cookies or chats.

| Endpoint | What it does |
| --- | --- |
| `GET /v1/linked-accounts` | The full list. With `since`: only changes |
| `PUT /v1/linked-accounts/{id}` | Create or update. The app makes the id |
| `DELETE /v1/linked-accounts/{id}` | Delete one |
| `DELETE /v1/linked-accounts` | Delete all, for when sync is turned off |
| `PUT /v1/linked-accounts/order` | Set the order |
| `PUT`, `DELETE /v1/linked-accounts/{id}/device` | Business: this device uses it, or stopped |

**Code:** `linkedaccount/LinkedAccountController`, `LinkedAccountService`, `LinkedAccount`, `LinkedAccountDevice`

**Rules**
- An update applies only with a higher `version`. Otherwise the stored item comes back and the app uses that.
- A delete always wins. The item stays as a tombstone for 90 days.
- If `since` is older than 90 days, the app gets the full list (`full: true`).
- Business members get the accounts of their workspaces. They change them with the workspace endpoints, not here.
- Types: WhatsApp, Instagram, Facebook, Telegram, Custom.

**Errors:** `plan-limit`, `plan-limit-locked`, `linked-account-not-found`, `personal-only`

## Personal plans and App Lock

A Personal user is on Free, Plus or Pro. The limits are data, so read the current ones in Theja Admin or `GET /v1/plans`.

| Limit | Meaning |
| --- | --- |
| `maxDevices` | Active devices |
| `maxLinkedAccounts` | Linked accounts |
| `desktop`, `sync`, `loginSync` | Features on or off |
| `appLock` | Whether the app may use App Lock |

**Code:** `billing/PlanCatalog`, `Plan`, `common/PlanProperties`, `user/MeController`, `user/ProductEventController`

**Rules**
- A user's plan is the best one paid for by any live source: Razorpay, a store or complimentary.
- App Lock is a flag. The server says if it is allowed (`appLock` in `/v1/me`). The app does the locking.
- After a downgrade nothing is deleted. New items are blocked until the user is under the limit.
- `POST /v1/events/upgrade-viewed` records that the upgrade offer was shown, once per user per day.

## Business

A Business has members, seats, one plan and one Owner.

| Role | Can do |
| --- | --- |
| Owner | Everything. One per Business |
| Admin | Members, invites, workspaces, policy, audit and stats. Not other Admins, the Owner or billing |
| Billing | Billing only. Uses the console, not Dual App. Takes no seat |
| Member (no role) | Uses Dual App with the workspaces they were given |

**Members and invites**

| Endpoint | What it does |
| --- | --- |
| `GET`, `PATCH /v1/business` | Profile. Only the Owner edits |
| `GET /v1/business/members`, `/members/{userId}` | List and details |
| `PATCH /v1/business/members/{userId}` | Change the Business role |
| `PATCH /v1/business/members/{userId}/seat` | Give or take the Owner's or an Admin's Dual App seat. Owner only |
| `POST …/members/{userId}/suspend`, `/resume`, `/remove` | Suspend, resume, remove |
| `POST …/members/{userId}/sign-out-all`, `/wipe`, `/devices/{deviceId}/sign-out` | Device actions |
| `POST /v1/business/transfer-owner` | Give ownership to an active Admin or Billing member |
| `POST /v1/business/invites` | Invite by email |
| `GET /v1/business/invites/{token}` | Preview an invite. Public |
| `POST /v1/business/invites/{id}/resend` | New link for 7 more days. Keeps the Business role and workspace roles |
| `DELETE /v1/business/invites/{id}` | Revoke an invite |

**Policy, audit and stats** (Owner and Admin)

| Endpoint | What it does |
| --- | --- |
| `GET`, `PUT /v1/business/policy` | Lock required, allowed types, devices per member |
| `GET /v1/business/audit`, `/audit/export` | Last 365 days; CSV of at most 10,000 rows |
| `GET /v1/business/stats` | Dashboard numbers |

**Code:** `business/BusinessController`, `BusinessService`, `MembershipService`, `BusinessLocks`, `AuditController`, `AuditService`

**Rules**
- People join only by invite, when they sign up. An invite lasts 7 days.
- An email with a Personal account can't join a Business.
- Only the Owner gives or takes the Admin and Billing roles.
- A pending invite holds a seat, except a Billing one and an Owner who won't use Dual App.
- An Owner or Admin without a seat uses only the console: app sign-in, refresh and license are 403 `no-seat`.
- App Lock (`requireLock`) needs a plan with App Lock. After a downgrade it stops for members; the choice is kept for a later upgrade.
- A member invite links to `<site-url>/invite/?token=…`; Owner, Admin and Billing invites to the console.
- Onboarding asks for no plan or seats. Every Business starts on the free plan; the Owner picks a plan and pays in the console.
- The Owner's name given at onboarding is kept on the invite. It is used when the Owner signs up without a `displayName`; a typed name wins.
- Inviting a pending email again replaces its roles. To keep them, use resend.
- **Suspend** signs the member out and keeps the seat. **Remove** frees the seat, wipes the devices and disables the user.
- **Wipe:** at its next refresh, the app gets 403 `device-wiped` and deletes the Business's data on that device.
- A narrower policy blocks new accounts and devices. It deletes nothing.
- Every change is written to the audit log. Phone numbers, codes and tokens never are.
- `POST /dev/businesses` creates a Business without Theja Admin. It exists only with dev tools on.

**Errors:** `business-role-required`, `not-business-admin`, `console-only`, `no-seat`, `not-enough-seats`, `email-in-use`, `invite-not-found`,
`invite-expired`, `member-not-found`, `member-suspended`, `business-suspended`, `business-deleted`,
`owner-change-not-allowed`, `invalid-transfer-target`, `device-wiped`

## Workspaces

A workspace is usually one customer of the Business. It holds linked accounts and the members who may use them.

| Endpoint | What it does |
| --- | --- |
| `GET`, `POST /v1/business/workspaces` | List, create |
| `GET`, `PATCH /v1/business/workspaces/{id}` | Read, edit |
| `POST …/workspaces/{id}/archive`, `/restore` | Hide, bring back within 30 days |
| `GET …/workspaces/{id}/members` | Who has access |
| `PUT`, `DELETE …/workspaces/{id}/members/{userId}` | Give or remove a role |
| `PUT /v1/business/members/{userId}/workspace-roles` | Set all roles of one member |
| `GET /v1/business/linked-accounts` | Linked accounts of all workspaces you manage |
| `POST …/workspaces/{id}/linked-accounts` | Add one |
| `PATCH`, `DELETE /v1/business/linked-accounts/{id}` | Edit, delete |

**Code:** `business/WorkspaceController`, `WorkspaceService`, `BusinessLocks`, `linkedaccount/LinkedAccountService`

**Rules**
- Roles are MANAGER and MEMBER. Owners and Admins manage every workspace. Billing has no access.
- The plan limits how many workspaces there are, and how many linked accounts each may have.
- **Over-limit locks:** after a downgrade the oldest items stay usable and the rest are locked. Nothing is deleted.
  The lock goes away with an upgrade, or when enough items are deleted or archived.
- The same phone number or username can't be added twice to one workspace.
- Names are unique among workspaces that are not archived.

**Errors:** `plan-limit`, `plan-limit-locked`, `workspace-not-found`, `workspace-name-taken`, `restore-window-passed`,
`invalid-workspace-member`, `type-not-allowed`, `duplicate-identifier`

## Business console sign-in and 2-step

The console uses the email-code endpoints with `"client": "CONSOLE"`.

| Endpoint | What it does |
| --- | --- |
| `POST /v1/auth/email/start`, `/verify` | With `client: CONSOLE` |
| `POST /v1/auth/console/totp` | Second step, if the user turned it on |
| `POST /v1/me/console-2fa/setup`, `/enable`, `/disable` | Manage 2-step |

**Code:** `auth/AuthService`, `ConsoleTwoStepController`, `ConsoleTwoStepService`, `common/security/Totp`

**Rules**
- Allowed: Owner, Admin, Billing and workspace managers.
- 2-step is each user's choice. It affects the console only, not the app.
- With 2-step on, verify answers `next: TOTP` and a `pendingToken` (5 minutes, 5 wrong codes).
- Lost phone: Theja staff reset it (`POST /admin/v1/users/{id}/console-2fa/reset`).

**Errors:** `not-business-admin`, `invalid-totp`, `invalid-pending-sign-in`

## Billing

### Where a plan can come from

| Source | Used for |
| --- | --- |
| Razorpay | Personal on desktop and web, and every Business |
| RevenueCat | Personal in the App Store and Google Play |
| Complimentary | Given free by a Theja Owner |

### Plans and prices

- `GET /v1/plans?region=IN` is public. It returns active plans with prices.
- A price belongs to a plan, a region and a period (monthly or yearly). With no price for the region, the US price is used.
- Changing a price means adding a new one. Existing subscribers keep theirs.

**Code:** `billing/PlanController`, `PriceService`, `PlanPrice`. **Errors:** `no-price`, `plan-not-found`

### Razorpay checkout

| Personal | Business (Owner, Billing) | What it does |
| --- | --- | --- |
| `GET /v1/billing/subscription` | `GET /v1/business/billing` | Current state |
| `POST /v1/billing/razorpay/subscriptions` | `POST /v1/business/billing/subscription` | Start a checkout |
| `POST /v1/billing/razorpay/verify` | `POST /v1/business/billing/verify` | Check the signature, apply the plan |
| `POST /v1/billing/razorpay/change` | `POST /v1/business/billing/change` | Change plan or period |
| `POST /v1/billing/razorpay/cancel` | `POST /v1/business/billing/cancel` | Cancel |
| | `POST /v1/business/billing/seats` | Change seats |
| | `POST /v1/business/billing/refund-request` | Ask Theja support for a refund |

**Code:** `billing/BillingController`, `BusinessBillingController`, `SubscriptionService`, `RazorpayClient`, `Signatures`

**Rules**
- One live subscription per owner. A stopped (`HALTED`) one is cancelled first when a new checkout starts.
- An upgrade applies now. A downgrade or a cancel applies at the end of the paid period.
- A Personal user with an active store subscription can't start a Razorpay checkout.
- At most 10 checkouts per hour.

**Errors:** `already-subscribed`, `store-subscription-active`, `subscription-not-active`, `no-subscription`, `no-price`,
`invalid-payment-signature`, `payment-provider-error`

### Manage subscription on the website

Personal users see, buy, change and cancel their plan at `<site-url>/manage-subscription`, through Razorpay.

| Endpoint | What it does |
| --- | --- |
| `POST /v1/web/subscription/start` | Emails a 6-digit code. The same 202 for unknown and Business emails, which get no code |
| `POST /v1/web/subscription/verify` | Swaps the code for a session: `{token, expiresAt}` |
| `POST /v1/web/subscription/handoff` | For the signed-in app (access token): `{code, expiresAt}` to open the page without an email code |
| `POST /v1/web/subscription/handoff/verify` | Swaps that code for the same session |
| `GET /v1/web/subscription` | The plan, its status and dates, price, accounts used, latest payment, refund (`refund`, `canCancelWithRefund`, `refundableAmount`), a lower plan waiting to start, and where a store subscription is managed |
| `GET /v1/web/subscription/quote?planCode=` | What a plan costs now: `{dueToday, nextAmount, nextOn}` in rupees |
| `POST /v1/web/subscription/change` | `{planCode}` → `{checkout, checkoutUrl}`: what Razorpay Checkout needs to open on the website, and Razorpay's own page for it |
| `POST /v1/web/subscription/payment` | What Checkout gave back (payment id, subscription id, signature) → the plan to show now |
| `POST /v1/web/subscription/cancel` | `{refund}` → the plan to show now |
| `POST /v1/web/subscription/logout` | Ends the session |

**Code:** `billing/WebSubscriptionController`, `WebSubscriptionService`, `AutoRefundService`, `AutoRefund`, `WebSession`, `WebHandoff`, and `SubscriptionService.choosePlan` and `planCheckout`

**Rules**
- A session lasts 30 minutes from sign-in and can't be extended. It opens only these endpoints and is not a device.
- The app opens `/manage-subscription#code=<code>`. The code goes after the `#`, so it is never sent to a web server or logged.
- The app's code works once, for 2 minutes. At most 30 per hour per user. On any error the page asks for the email code.
- Only hashes of the session token and the app's code are stored (`web_sessions`, `web_handoffs`).
- Buying: monthly, at the Indian price. The plan starts when `/payment` or Razorpay's webhook confirms the payment, whichever comes first.
- Changing: always a new subscription that the user approves in Razorpay Checkout, because Razorpay can't update a UPI or bank mandate. A higher plan starts on approval and charges the difference for the days left; a lower one charges nothing and starts at the next renewal. Only one change per paid period. An unapproved change is dropped after 24 hours.
- Cancelling within 7 days of the user's first Razorpay payment ever: the plan is refunded in full and ends at once. After an upgrade only the upgrade's payment is refunded, and the plan before it stays until its paid period ends, then stops. Once per user (`auto_refunds`); staff are not involved. A refund that failed part-way can be finished for 24 hours.
- A lower plan gives no refund: the higher one stays until the renewal.
- Cancelling later: no refund, also for an upgrade, and the plan stays until the paid period ends.
- Store subscriptions are only shown, never changed, cancelled or refunded.
- Razorpay Checkout opens on the website and hands the result to the page. Razorpay's own page (`checkoutUrl`) doesn't return to it.

**Errors:** `invalid-code`, `code-expired`, `too-many-attempts`, `invalid-handoff`, `session-expired`, `personal-only`,
`already-subscribed`, `change-pending`, `subscription-not-active`, `store-subscription-active`, `no-subscription`, `no-price`,
`refund-already-used`, `refund-not-available`, `payment-provider-error`

### Seats

Seats can't go below the plan's minimum (`includedSeats`), or below the seats in use plus pending invites. That is 400 on `seats`.

| Payment method | More seats | Fewer seats |
| --- | --- | --- |
| Card | Now (`APPLIED`) | At the end of the period (`SCHEDULED`) |
| UPI, bank mandate or unknown | Needs approval (`APPROVAL_NEEDED`) | Needs approval, then at the end of the period |

UPI can't change an approved amount. So the server makes a **replacement subscription**:

1. The answer has `APPROVAL_NEEDED` and the data to open Razorpay Checkout.
2. For more seats, the user pays for the days left. This is stored as a `SEAT_TOPUP` payment.
3. After approval the old subscription is cancelled at the end of its period, and the new one starts then.
4. If nobody approves within 24 hours, nothing changes.

### When a payment fails

| Razorpay status | Personal | Business |
| --- | --- | --- |
| `PENDING` (Razorpay is retrying) | Plan stays | `GRACE`: plan stays, with a warning |
| `HALTED` (retries ended) | Back to Free | `RESTRICTED`: free limits, but plan and seats are kept |
| Paid again | Plan returns | `ACTIVE` |
| `CANCELLED`, `COMPLETED` | Free when the paid period ends | Free when the paid period ends |

### Webhooks

| Endpoint | Check | If the check fails |
| --- | --- | --- |
| `POST /v1/webhooks/razorpay` | Signature on the raw body | 400 |
| `POST /v1/webhooks/revenuecat` | `Authorization` header | 401 |

Each event is stored once in `billing_events`, then processed. After the check passes the answer is always 200.
A failed event keeps its error. The hourly job tries it again for 3 days, and staff can retry it by hand.

**Code:** `billing/WebhookController`, `WebhookService`, `RevenueCatWebhookService`, `BillingEvent`

### RevenueCat

- The app buys in the store. Then it calls `POST /v1/billing/revenuecat/sync` (20 per hour), and a webhook also arrives.
- Both only trigger a **refresh**. The server reads the real state from RevenueCat's API.
- The RevenueCat user id must be our user id.
- Entitlements map to plans in `app.revenuecat.entitlements`.
- Store sandbox purchases are ignored unless `APP_REVENUECAT_ALLOW_SANDBOX=true`.
- Only the user can cancel or refund, in the store.

**Code:** `billing/RevenueCatClient`, `SubscriptionService`

### Complimentary plans

Theja Owners give them with `POST /admin/v1/users/{id}/complimentary-subscription` or the same path under `businesses`.
`DELETE` ends one at once.

| Mode | Ends |
| --- | --- |
| `FIXED` | On the date given |
| `RECURRING` | Never by itself. Renewed monthly or yearly by the hourly job |
| `LIFETIME` | Never |

### Refunds

`POST /admin/v1/payments/{id}/refund` (Theja Owner or Finance, with a step-up code). Whole rupees; no amount means all that is left.

- The refund is `PENDING` until Razorpay confirms it by webhook. Then the payer gets an email.
- **Partial refund:** the plan stays.
- **Full refund of the latest charge:** the subscription is cancelled and the plan ends at once.
- **Full refund of an older charge or a seat top-up:** the plan stays.
- If the refund fails later, the plan stays ended. This is audited.

**Code:** `billing/RefundService`, `Refund`. **Errors:** `payment-not-found`, `payment-not-refundable`, `store-refund-only`

## Account deletion

### A user's own account

| Where | Endpoints |
| --- | --- |
| App | `POST /v1/me/deletion/start`, then `/confirm` with the emailed code |
| Website, no sign-in | `POST /v1/account-deletion/start`, `/verify` (summary and `deletionToken`), `/confirm` |
| Theja Admin | `DELETE /admin/v1/users/{id}` (Owner, step-up) |

**Code:** `user/AccountDeletionController`, `WebsiteAccountDeletionController`, `AccountDeletionService`

- The account is deleted at once. All devices are signed out and Personal linked accounts are removed.
- Razorpay subscriptions are cancelled. If that fails, the delete still works and the cancel is retried.
- Sign in with Apple is revoked at Apple, on every way of deleting a user (`auth/AppleTokenService`, needs the
  [key](testing.md#sign-in-with-apple-key)). If that fails, the delete still works and it is retried every hour for 7 days.
  Someone whose token was never kept is revoked only if the app sends a fresh `appleAuthorizationCode` with `/v1/me/deletion/confirm`.
  `/v1/me/deletion/start` says when that is needed: 202 with `{"appleAuthorizationNeeded": true}`. It is false for everyone else.
- Store subscriptions can't be cancelled by us. The answer is then 200 with `storeSubscriptionActive: true`. Otherwise it is 204.
- A Business Owner must transfer ownership first.
- The email can sign up again as a new account.
- The website gives the same 202 for unknown emails.

**Errors:** `owner-must-transfer`, `invalid-code`, `invalid-deletion-token`

### A whole Business

1. The Owner calls `POST /v1/business/deletion-request/code` and gets a code by email.
2. The Owner calls `POST /v1/business/deletion-request` with the code and a reason. Theja support gets an email. Nothing is deleted yet.
3. The Owner can cancel with `DELETE /v1/business/deletion-request`.
4. A Theja Owner deletes it: `DELETE /admin/v1/businesses/{id}`, with a step-up code and the exact Business name.

Members are removed and their devices wiped. If the delete stops half-way, run it again.

**Errors:** `deletion-already-requested`, `no-deletion-request`, `business-deleted`

## Data retention

| Data | Kept for |
| --- | --- |
| Email codes, sign-up and deletion tokens | 10 minutes |
| Pending sign-ins | 5 minutes |
| Refresh tokens | 60 days |
| Licenses (audit copy) | 90 days after they expire |
| Deleted linked accounts | 90 days |
| Invites | 30 days after they expire |
| Apple tokens of deleted users still to revoke | At most 7 days |
| Site failure reports | 180 days |
| Activity days, product events | 400 days |
| Business audit log | 365 days are shown |
| Name, email and phone of a deleted user in billing events and audit | Removed after 28 days |
| The deleted user's record and devices | Removed after 365 days |
| Payments, subscriptions, refunds | Kept |

MongoDB removes expired rows about once a minute, so allow a short delay.
The 28 and 365 day steps run at 02:30 IST (`app.retention`).

## Theja Admin

The API for Theja staff, under `/admin/v1`. The pages are on the website at `/admin`.
Staff are in `staff`, never in `users`.

### Staff sign-in

| Endpoint | What it does |
| --- | --- |
| `POST /admin/v1/auth/email/start`, `/email/verify` | Emailed code. The email must be in the allowed domain |
| `POST /admin/v1/auth/totp` | Authenticator code |
| `POST /admin/v1/auth/skip-totp` | Continue without an authenticator |
| `POST /admin/v1/auth/step-up/email` | Email a code for a sensitive action |
| `POST /admin/v1/auth/refresh`, `/logout` | Uses the HttpOnly cookie |
| `GET /admin/v1/me/security`, `/me/totp…` | Own authenticator and sessions |

**Code:** `admin/AdminAuthService`, `StaffAccess`, `StaffSecurityService`, `AdminTokenService`, `AdminSecurityConfig`

- The authenticator is optional, unless `app.admin.require-totp` is `true`.
- **Step-up** means a fresh code for a sensitive action, sent as `totpCode`. Staff with an authenticator use it.
  Others use an emailed code.
- The first Owner comes from `APP_ADMIN_BOOTSTRAP_OWNER_EMAIL`, while there is no Owner.
- Every change needs a `reason` (5 to 500 characters) and is audited. Notes and own-security changes need no reason.

### What each role can do

| Area | Owner | Support | Finance | Viewer |
| --- | --- | --- | --- | --- |
| See users, Businesses, subscriptions, payments, plans, site health | yes | yes | yes | yes |
| See linked accounts (masked) | yes | yes | no | no |
| Reveal a phone number or username (step-up) | yes | yes | no | no |
| Disable, enable or sign out a user; reset console 2-step | yes | yes | no | no |
| Onboard, edit, suspend or resume a Business; transfer its Owner | yes | yes | no | no |
| Change a Business's plan and seats | yes | no | yes | no |
| Prices, refunds, payments CSV, webhook payloads | yes | no | yes | no |
| Billing figures in analytics | yes | no | yes | no |
| Create or edit plans (step-up) | yes | no | no | no |
| Complimentary plans | yes | no | no | no |
| Delete a user or Business (step-up) | yes | no | no | no |
| Staff, analytics export, snapshots | yes | no | no | no |
| Add notes | yes | yes | yes | no |
| Audit log | all | own actions | own actions | no |
| Audit log of one Business | yes | yes | yes | no |
| Set site support | yes | yes | no | no |

### Endpoints by area

| Area | Paths under `/admin/v1` | Code |
| --- | --- | --- |
| Search and dashboard | `/search`, `/dashboard` | `AdminUserService`, `AdminDashboardService` |
| Users | `/users…`, `/linked-accounts/{id}/reveal` | `AdminUserController`, `AdminUserService` |
| Businesses | `/businesses…` | `AdminBusinessController`, `AdminBusinessService` |
| Notes | `/users/{id}/notes`, `/businesses/{id}/notes` | `NoteService` |
| Plans and prices | `/plans…`, `/razorpay/plans` | `AdminPlanController`, `AdminPlanService` |
| Money | `/subscriptions`, `/payments…`, `/billing-events…` | `AdminBillingController`, `AdminBillingService` |
| Analytics | `/analytics/{tab}`, `/analytics/export`, `/analytics/snapshot` | `AdminAnalyticsService`, `DailyStatsService`, `RevenueService` |
| Site health | `/site-health…`, `/site-support` | `SiteHealthService` |
| Audit | `/audit-events` | `StaffAuditService` |
| Staff | `/staff…` | `AdminStaffService` |

**Good to know**
- Analytics counts most numbers live and reuses an answer for up to 5 minutes. Daily totals come from the 02:00 IST job. Older days can't be rebuilt.
- Analytics tabs: overview, growth, engagement, devices, linked-accounts, businesses, revenue, funnel, retention. The range is at most 400 days.
- Prices are in INR only. Razorpay plans can also be linked instead of created.
- The last active Owner can't be removed, and nobody can change their own role.

**Errors:** `admin-not-staff`, `invalid-totp`, `totp-enrolment-required`, `totp-required`, `admin-session-expired`, `forbidden`,
`step-up-required`, `admin-role-required`, `last-owner`, `self-change-not-allowed`, `staff-not-found`, `user-not-found`,
`business-not-found`, `email-is-personal`, `owner-already-joined`, `owner-not-joined`, `price-not-found`,
`billing-event-not-found`, `billing-event-processed`

## Emails

**Code:** `notification/EmailNotificationListener`, `SmtpEmailSender`. Templates: `src/main/resources/templates`.

| When | Template |
| --- | --- |
| Sign-in, sign-up or account deletion code | `sign-in-code` |
| New account | `welcome` |
| New device | `new-device` |
| Old refresh token used again | `signed-out-for-safety` |
| Account deleted | `account-deleted` |
| Business Owner invite, member invite | `business-owner-invite`, `member-invite` |
| Business deletion: code, request, cancel | `business-deletion-code`, `business-deletion-request`, `business-deletion-cancelled` |
| Plan started or changed | `plan-activated`, `plan-changed` |
| Complimentary plan | `complimentary-granted` |
| Payment received or failed | `payment-receipt`, `payment-failed` |
| Store payment problem | `store-billing-issue` |
| Subscription cancelled | `subscription-cancelled` |
| Back to the free plan | `back-to-free`, `back-to-free-business` |
| Refund asked for, refund done | `refund-request`, `refund-processed` |
| Staff invite, step-up code, authenticator reset | `staff-invite`, `staff-step-up-code`, `staff-totp-reset` |

- Every email about a Business goes to the Owner's current email. Before the Owner joins, it goes to the pending Owner invite's email. A Business has no separate billing or contact details.
- Request emails go to `APP_MAIL_SUPPORT_EMAIL`. With none set, a refund request answers 503 and deletion requests send no email.
- `business-invoice`, `invoice-overdue` and `support-received` exist, but no code uses them.

## Test accounts

Emails like `testda…@theja.in` are test accounts, under `local` and `test` only.

- They never get email. Codes and invite links are written to the log (invite links only when a mail server is set).
- `POST /admin/v1/test-accounts/reset` (Theja Owner, step-up) deletes them all with their data. Without test accounts on, this path is 404.

**Code:** `common/TestAccounts`, `admin/TestAccountResetService`. How to use them: [testing.md](testing.md#test-accounts).

## Site-failure reports and site support

| Endpoint | What it does |
| --- | --- |
| `POST /v1/reports/site-failures` | The app reports 1 to 50 sites that failed to load |
| `GET /v1/site-support` | How well each site works. Uses an `ETag` |
| `GET /admin/v1/site-health`, `/{domain}` | Staff see failures by site |
| `PUT /admin/v1/site-support` | Staff set the support status |

**Code:** `report/SiteFailureController`, `SiteSupportController`, `admin/SiteHealthService`

**Rules**
- Only the host name is sent, such as `web.whatsapp.com`. Never a full address.
- At most 100 calls per hour per device.
- Site health shows the last 7 days by default, 90 at most. It never shows which user reported.
