# Testing guide

For testers. What each feature does is in [features.md](features.md).

- **Test server:** profile `test`. The site is `https://test-dualapp.theja.in`, and the Business console is `https://tcd.theja.in`.
- **Your machine:** see [README.md](../README.md#run-it-on-your-machine).
- **Never test on production.** Test accounts are switched off there.

Ask a developer for access to the test server's log and for a staff account.

## Test accounts

Use emails that start with `testda` and end with `@theja.in`, for example `testda.free1@theja.in`.
You can make up any name in between. The mailbox does not need to exist.

These addresses never get email. Look in the server log instead:

| Look for | You get |
| --- | --- |
| `[OTP] (local/test) email=…, code=…` | The 6-digit code: sign-in, deletion or step-up |
| `[INVITE] <email> <link>` | The invite link. The token is at the end |
| `[TEST-MAIL] skipped <template> <email>` | The name of the email that would have been sent |

`[TEST-MAIL]` lines appear only when the server has a mail server set, as on the test server.
`[OTP]` and `[INVITE]` lines also work on your machine with the `local` profile. Console links there open
`APP_MAIL_CONSOLE_URL`, so set it to your own console. Without it they point to the production console.

To check how an email **looks**, use a real mailbox you own. Under `local` no email is sent, so do this on the test server.

> On `local` and `test`, the log shows the code of **every** address, not only test ones. On `local`, every invite link too.
> Treat the test server's log as private.

### Start again

`POST /admin/v1/test-accounts/reset` with `{"reason": "...", "totpCode": "..."}`. You must be a Theja Owner, with a step-up code.

It deletes, for good, every test user, test staff member and invite to a test address, and every Business owned by one.
Normal accounts stay. You stay too, even if your own address is a test one. The answer counts what was deleted.
If `subscriptionCancelsFailed` is above 0, check those in the Razorpay dashboard.

## Set up each role

### Personal

| You need | Do this |
| --- | --- |
| Free user | Sign up with a `testda…` email, `intent: SIGN_UP` |
| Paid user, fast | Ask a Theja Owner for a complimentary plan on the user's page |
| Paid user, real flow | Pay in Razorpay test mode, or in a store sandbox |

### Business

1. **Owner:** in Theja Admin, onboard a Business with a `testda…` Owner email. Open the `[INVITE]` link and sign up.
   Or, with dev tools on, call `POST /dev/businesses`. It returns the invite token.
2. **Admin or Billing:** the Owner invites them with that role. Only the Owner can.
3. **Member:** the Owner or an Admin invites them with no role, and picks workspaces.
4. **Workspace manager:** give a member the MANAGER role in a workspace.

Use a different email for each person. An email with a Personal account can't join a Business.

### Theja staff

1. The first Owner: set `APP_ADMIN_BOOTSTRAP_OWNER_EMAIL` to their email and `APP_ADMIN_ALLOWED_DOMAIN` to `theja.in`.
   Then sign in at `/admin`. This works only while there is no Owner.
2. Other staff: an Owner invites them as Owner, Support, Finance or Viewer.
3. At sign-in choose **skip**, or add an authenticator. Test both.

On a new database the Owner must first create the plans: at least a free plan for Personal and one for Business.

## App Store and Play review

Reviewers can't read our email, so review accounts sign in with a fixed code. It works on every server, production too.
Starting the server creates no account: each account is made the first time someone signs up with its email in the app.

1. Pick the emails: usually two, one that stays on Free and one for a paid plan. Each must be used for nothing else: not a
   staff email, a Business user or someone with a Business invite.
2. Pick 6 random digits, not `123456`. All review emails share this code.
3. Set `APP_REVIEW_ACCOUNT_EMAIL` (the emails, separated by commas, for example
   `review-free@example.com,review-pro@example.com`) and `APP_REVIEW_ACCOUNT_CODE` on the server and restart it. Never
   write the code in this repo.
4. Set `APP_REVENUECAT_ALLOW_SANDBOX=true` while a store review runs, so reviewers can test purchases with sandbox payments.
5. In the app, sign up once with each email and the code.
6. In Theja Admin, give the paid review account its plan with **Complimentary**.
7. In App Store Connect (App Review Information) and Play Console (App access), enter the emails as user names and the
   code as the password. Add a note such as: "Enter the email. No email arrives. Type the 6-digit password as the code."

- [ ] The code works again and again, for sign-in, for sign-up, and for deleting the account in the app. No code is emailed.
- [ ] It does not work in the Business console, in Theja Admin or for account deletion on the website.
- [ ] 5 wrong codes in an hour → 429 `rate-limited` for that network only. Other networks still work.
- [ ] At the device limit → the longest unused device is signed out. To use several devices at once, give the account a
      complimentary plan with more devices. Deleting the account loses that plan.

If an account was deleted, sign up again before the next review. When no review is running, clear both settings and restart.

## Sign in with Apple key

Apple asks apps to end Sign in with Apple when an account is deleted. The server needs a key for that. Without it, this is off.

1. In [Apple Developer](https://developer.apple.com/account), open **Certificates, Identifiers & Profiles** → **Keys** and add a key.
2. Turn on **Sign in with Apple** and choose the app's primary App ID. Register the key.
3. Download the `.p8` file. Apple allows this only once, so keep it safe. The **Key ID** is on the same page.
4. The **Team ID** is under **Membership details**.
5. Set `APP_APPLE_TEAM_ID`, `APP_APPLE_KEY_ID` and `APP_APPLE_PRIVATE_KEY` on the server and restart it.
   An env file holds one line per value, so write the text of the `.p8` file on one line, without quotes. This prints it:

```bash
grep -v -- '-----' AuthKey_XXXXXXXXXX.p8 | tr -d '\n'
```

Never commit the key or paste it in a chat. A key that can't be read stops the server at startup, with a message naming the setting.

To check it: sign in with Apple in the app and delete the account. Then look in the Apple Account settings, under Sign in with Apple:
Dual App is gone from the list.

## Test payments

### Razorpay test mode

The server must use Razorpay **test** keys, and a webhook must point to `/v1/webhooks/razorpay`.
No real money moves.

| Method | Use | Result |
| --- | --- | --- |
| UPI | `success@razorpay` | Paid |
| UPI | `failure@razorpay` | Failed |
| Card | A card from Razorpay's **subscription** test list, any future date, any CVV | Paid |

- Card numbers change, so take them from [Razorpay's test cards](https://razorpay.com/docs/payments/payments/test-card-details).
- To test renewals and failed renewals, use test charges in the dashboard. See [Test Subscriptions](https://razorpay.com/docs/payments/subscriptions/test).
- In test mode, cancelling a UPI payment may count as paid. Use `failure@razorpay` to test a failure.
- Your machine can't get webhooks without a public address. There, `verify` still turns the plan on, but renewals and refunds won't update.

### Store sandbox (RevenueCat)

1. The server needs `APP_REVENUECAT_ALLOW_SANDBOX=true`. Otherwise sandbox purchases are ignored.
2. Use an Apple sandbox account or a Google Play license tester.
3. Buy in the app. The plan should change within seconds.

Sandbox subscriptions renew in minutes, not months. This is a quick way to test renewal and expiry.

## Checklists

Limits below are called N, because staff can change them. Read the real ones in Theja Admin or `GET /v1/plans`.

### Sign-in

- [ ] Sign up with a new email → account on the free plan, welcome email.
- [ ] Sign up with an email that has an account → 409 `account-exists`.
- [ ] Sign in with an unknown email → 404 `account-not-found`.
- [ ] Wrong code → 401 `invalid-code`. After too many → 429 `too-many-attempts`; a new code works.
- [ ] Code older than 10 minutes → 401.
- [ ] Ask for a second code → the first one stops working.
- [ ] Ask for more than 5 codes in an hour → 429 `rate-limited` with a `Retry-After` header. `testda…` addresses may ask for 30 sign-in codes.
- [ ] Google and Apple with no account → 404 with a `signUpToken`; finishing the sign-up works.
- [ ] Google with the email of an existing account → signs in to that account.
- [ ] Use an old refresh token again → 401 `token-reused`, and that device is signed out.
- [ ] Sign out → the access token stops working at once.

### Devices

- [ ] Sign in on N devices → works. One more → 409 `device-limit` with the device list.
- [ ] Pick a device to remove → sign-in finishes, and the old device is signed out.
- [ ] Remove device A from device B → A gets 403 `device-removed` next time it is online, and erases its accounts.
- [ ] Sign in again on the same install → no new device.
- [ ] New device → email.

### Licenses

- [ ] Free user → `exp` is 7 days away, `grace` 7 days later.
- [ ] Paid user → `exp` is the end of the paid period, `grace` 7 days later.
- [ ] Turn off the internet → the app works until `grace`, then asks to connect.
- [ ] Change the plan, get a new license → new limits.
- [ ] Business console session → 403 `no-license-for-web`.

### Linked accounts

- [ ] Add up to N → works. One more → 409 `plan-limit`.
- [ ] Add on one device → shows on the other after sync.
- [ ] Delete on one device → goes away on the other.
- [ ] Edit the same item on two offline devices → the higher version wins on both.
- [ ] Downgrade with more than N accounts → nothing is deleted, and adding is refused.

### Personal billing

- [ ] Pay in Checkout → plan changes at once; emails for the plan and the receipt.
- [ ] Payment fails → plan does not change.
- [ ] Start another checkout while subscribed → 409 `already-subscribed`.
- [ ] Upgrade → now. Downgrade → at the end of the period.
- [ ] Cancel → plan stays until the end of the period, then free, with an email.
- [ ] Renewal keeps failing until Razorpay stops → back to Free. Paying again brings the plan back.
- [ ] Active store subscription, then Razorpay checkout → 409 `store-subscription-active`.
- [ ] Website Manage subscription: buy Plus with a test UPI payment → Razorpay opens on the website, then the payment is shown and the plan starts.
- [ ] There, change Plus to Pro → Razorpay asks for the price shown, Pro starts, and Razorpay shows the old subscription cancelled at cycle end.
- [ ] There, change Pro to Plus → nothing charged for the plan, Pro stays, Plus is shown for the next renewal.
- [ ] There, cancel within 7 days → full refund in Razorpay, back to Free at once. Buy again and cancel → no second refund.
- [ ] There, buy Plus, change to Pro and cancel, all within 7 days → only the Pro payment is refunded, back to Plus until the period ends, no renewal.
- [ ] There, a store subscription → only the link to the store.
- [ ] Buy, restore and cancel in a store → plan follows the store.
- [ ] App Lock is offered only when `appLock` is true in `/v1/me`.

The end of a period is handled by a job at **minute 5 of every hour**. Allow up to an hour.

### Business members

- [ ] Invite → email or `[INVITE]` line; joining works and takes a seat.
- [ ] Invite more people than free seats → 409 `not-enough-seats`, and nobody is invited.
- [ ] Open an invite after 7 days → 410 `invite-expired`.
- [ ] Resend a pending invite → a new link; the old one stops working; the roles stay.
- [ ] Take the Owner's seat → `seats.used` goes down by one and `seats.free` up by one. Pending invites still hold seats.
- [ ] Onboard a Business → no plan is asked and it is on the free plan; the Owner can pay for a plan in the console.
- [ ] Owner signs up without a name → gets the name given at onboarding.
- [ ] Billing member signs in to the app → 403 `console-only`.
- [ ] Owner without a seat signs in to the app → 403 `no-seat`; after the seat is given it works.
- [ ] App Lock can be turned on only when the plan has it (`planAllowsAppLock` in the policy).
- [ ] Sign in with an invited email that has no account → 404 `account-not-found` with `invite`.
- [ ] Member with no role and no managed workspace opens the console → 403 `not-business-admin`.
- [ ] Admin tries to change the Owner or another Admin → refused.
- [ ] Suspend → signed out everywhere, sign-in gives 403 `member-suspended`. Resume → works again.
- [ ] Wipe → at the next refresh the app gets `device-wiped` and deletes the Business's data.
- [ ] Remove → the seat is free.
- [ ] Transfer ownership → the old Owner becomes Admin.
- [ ] Policy: a smaller device limit blocks new devices only. A type that is not allowed can't be added.
- [ ] Every change shows in the audit log, with no phone numbers.

### Workspaces and locks

- [ ] Create up to N workspaces → works. One more → 409 `plan-limit`.
- [ ] Same phone number twice in one workspace → 409 `duplicate-identifier`.
- [ ] Archive → members no longer see it. Restore within 30 days → back.
- [ ] Downgrade with too many workspaces → the oldest stay usable, the rest are **locked**. Nothing is deleted.
- [ ] Edit something locked → 409 `plan-limit-locked`.
- [ ] Upgrade, or archive enough → locks go away.

### Business seats and billing

- [ ] Card, more seats → at once (`APPLIED`). Fewer → at the end of the period (`SCHEDULED`).
- [ ] UPI, more seats → `APPROVAL_NEEDED`. Checkout charges only the days left. After approval the seats are there.
- [ ] UPI, fewer seats → approval, then the change at the end of the period.
- [ ] UPI, close Checkout without approving → nothing changes, and after 24 hours the request is gone.
- [ ] Ask twice → the second request replaces the first.
- [ ] Fewer seats than in use, or than the plan's minimum → 400 on `seats`.
- [ ] Renewal fails → status `GRACE`, everything works.
- [ ] Razorpay stops retrying → `RESTRICTED`, free limits and locks. Paying again → normal.
- [ ] Refund request → support gets an email.

### Refunds (Theja Owner or Finance)

- [ ] Partial refund → email to the payer, plan stays.
- [ ] Full refund of the latest payment → plan ends and the subscription is cancelled.
- [ ] Full refund of an older payment or a seat top-up → plan stays.
- [ ] Support or Viewer tries → 403 `admin-role-required`.
- [ ] No step-up code → 401 `step-up-required`.
- [ ] The status goes from `PENDING` to `PROCESSED` after Razorpay's webhook.

### Complimentary plans (Theja Owner)

- [ ] Fixed → ends within an hour of its date.
- [ ] Lifetime → license `exp` is 365 days away.
- [ ] Revoke → back to the plan the user pays for, or free.

### Deletion

- [ ] In the app: code, then confirm → signed out everywhere, email sent.
- [ ] On the website, without signing in: code, summary, confirm → same result.
- [ ] Website with an unknown email → same answer as a known one.
- [ ] Use the website's `deletionToken` twice → 401 `invalid-deletion-token`.
- [ ] Business Owner → 409 `owner-must-transfer`.
- [ ] Signed in with Apple → Dual App is gone from the Apple Account's Sign in with Apple list.
- [ ] `/v1/me/deletion/start` → 202 with `appleAuthorizationNeeded`: true only for an Apple sign-in with no token kept, while the key is set.
- [ ] With a store subscription → deleted, and told to cancel in the store.
- [ ] Sign up again with the same email → a new, empty account.
- [ ] Business deletion: request with code → support email. Again → 409 `deletion-already-requested`. Cancel → works.
- [ ] Theja Owner deletes the Business → members get 403 `business-deleted` or can't sign in, and devices are wiped.

### Retention

These take days. On a test server ask a developer to change the date in the database, then check the next run.

- [ ] 28 days after deletion → name, email and phone are gone from billing events and the audit log (02:30 IST).
- [ ] 365 days after deletion → the user record is gone. Payments are still there.
- [ ] 90 days after deletion → linked-account tombstones are gone.

The full list is in [features.md](features.md#data-retention).

### Theja Admin

- [ ] An email outside the domain, or not staff → 202, but no code is sent.
- [ ] Sign in and skip the authenticator. Sign in with one.
- [ ] 30 minutes idle, or 8 hours → must sign in again.
- [ ] Try each action with each role. The table is in [features.md](features.md#what-each-role-can-do).
- [ ] Linked accounts are masked. Reveal needs a code and shows in the audit log.
- [ ] Any change without a reason → 400.
- [ ] Edit a plan limit → applies within a minute.
- [ ] Remove the last Owner → 409 `last-owner`.
- [ ] Support and Viewer see no billing figures in analytics.

### Site failures

- [ ] Open a broken site in the app → it shows in site health, without the user.
- [ ] Change a site's support status → the app shows it after its next check.

## Problem types

Every error has a `type`. Use it in bug reports, with the time and the endpoint.
The table comes from `common/exception/ErrorCode`. The text is what the server sends by default.

| Type | Status | Meaning |
| --- | --- | --- |
| `/problems/account-not-found` | 404 | No account uses this email. Create an account instead. |
| `/problems/account-exists` | 409 | An account already uses this email. Sign in instead. |
| `/problems/account-disabled` | 403 | This account is disabled. |
| `/problems/email-required` | 422 | An email address is needed to create an account. Allow sharing your email and try again. |
| `/problems/invalid-code` | 401 | The code is wrong or no longer valid. |
| `/problems/code-expired` | 401 | The code has expired. Request a new one. |
| `/problems/too-many-attempts` | 429 | Too many wrong codes. Request a new one. |
| `/problems/invalid-id-token` | 401 | The sign-in token could not be verified. |
| `/problems/invalid-sign-up-token` | 401 | This sign-up can no longer be completed. Start again. |
| `/problems/invalid-deletion-token` | 401 | This deletion can no longer be completed. Start again. |
| `/problems/invalid-handoff` | 401 | This link has expired or was already used. Sign in with your email. |
| `/problems/session-expired` | 401 | Sign in again. |
| `/problems/invalid-pending-sign-in` | 401 | This sign-in can no longer be completed. Sign in again. |
| `/problems/invalid-refresh-token` | 401 | Sign in again. |
| `/problems/token-reused` | 401 | This session was ended for security. Sign in again. |
| `/problems/device-limit` | 409 | Your plan's device limit is reached. Remove a device to sign in here. |
| `/problems/device-not-found` | 404 | No such device on your account. |
| `/problems/plan-limit` | 409 | Your plan's linked-account limit is reached. Upgrade or remove one to add another. |
| `/problems/plan-limit-locked` | 409 | This is over your plan's limit. Upgrade, or delete or archive something to free a place. |
| `/problems/linked-account-not-found` | 404 | No such linked account on your account. |
| `/problems/personal-only` | 403 | This is available to Personal accounts only. |
| `/problems/email-in-use` | 409 | This email already has an account. |
| `/problems/not-enough-seats` | 409 | There are not enough free seats for these invites. |
| `/problems/invite-not-found` | 404 | No such invite. |
| `/problems/invite-expired` | 410 | This invite has expired. Ask for a new one. |
| `/problems/business-suspended` | 403 | This Business is suspended. |
| `/problems/business-deleted` | 403 | This Business has been deleted. |
| `/problems/deletion-already-requested` | 409 | This Business's deletion has already been requested. |
| `/problems/no-deletion-request` | 409 | This Business has no deletion request to cancel. |
| `/problems/member-suspended` | 403 | Your access to this Business is suspended. |
| `/problems/not-business-admin` | 403 | The console is for Business owners, admins and billing members. |
| `/problems/business-role-required` | 403 | Your Business role does not allow this. |
| `/problems/member-not-found` | 404 | No such member in your Business. |
| `/problems/owner-must-transfer` | 409 | A Business Owner can't delete their account; transfer ownership first. |
| `/problems/owner-change-not-allowed` | 409 | The Owner can't be changed, suspended or removed. Transfer ownership first. |
| `/problems/no-license-for-web` | 403 | Licenses are for Dual App devices, not Business console sessions. |
| `/problems/invalid-transfer-target` | 409 | Ownership can only go to an active Admin or Billing member. |
| `/problems/device-wiped` | 403 | Your admin removed this device. Delete this Business's data on it. |
| `/problems/device-removed` | 403 | This device was removed from your account. Its accounts were erased. |
| `/problems/console-only` | 403 | Billing members use the Business console, not Dual App. |
| `/problems/no-seat` | 403 | Your role doesn't include a Dual App seat. Ask your Owner to give you a seat. |
| `/problems/workspace-not-found` | 404 | No such workspace in your Business. |
| `/problems/workspace-name-taken` | 409 | Another workspace of your Business already has this name. |
| `/problems/restore-window-passed` | 409 | A workspace can be restored only within 30 days of archiving it. |
| `/problems/invalid-workspace-member` | 409 | Workspace roles are only for active members of your Business who are not Billing members. |
| `/problems/type-not-allowed` | 409 | This workspace doesn't allow linked accounts of this type. |
| `/problems/duplicate-identifier` | 409 | This workspace already has a linked account with this identifier. |
| `/problems/admin-not-staff` | 403 | This account has no access to Theja Admin. |
| `/problems/invalid-totp` | 401 | The authenticator code is wrong. |
| `/problems/totp-enrolment-required` | 403 | Set up an authenticator app to sign in. |
| `/problems/totp-required` | 409 | Theja requires an authenticator app; replace it instead. |
| `/problems/admin-session-expired` | 401 | Sign in again. |
| `/problems/forbidden` | 403 | This request must come from the Theja Admin site. |
| `/problems/step-up-required` | 401 | Enter a current authenticator code, or the emailed code, to do this. |
| `/problems/admin-role-required` | 403 | Your staff role does not allow this. |
| `/problems/last-owner` | 409 | The last active Owner can't be demoted, disabled or removed. |
| `/problems/self-change-not-allowed` | 409 | Ask another Owner to change your own access. |
| `/problems/staff-not-found` | 404 | No such staff member. |
| `/problems/user-not-found` | 404 | No such user. |
| `/problems/business-not-found` | 404 | No such Business. |
| `/problems/plan-not-found` | 404 | No such plan. |
| `/problems/price-not-found` | 404 | No such price. |
| `/problems/no-price` | 404 | This plan has no price for this region and period. |
| `/problems/no-subscription` | 404 | There is no subscription to change. |
| `/problems/already-subscribed` | 409 | There is already an active subscription. |
| `/problems/subscription-not-active` | 409 | This subscription has ended or was stopped. Start a new one. |
| `/problems/store-subscription-active` | 409 | You already pay through the App Store or Google Play. Manage that subscription in the store. |
| `/problems/invalid-payment-signature` | 400 | The payment could not be verified. |
| `/problems/payment-provider-error` | 502 | The payment provider refused the request. |
| `/problems/payment-not-found` | 404 | No such payment. |
| `/problems/payment-not-refundable` | 409 | Only a captured payment can be refunded. |
| `/problems/store-refund-only` | 409 | App Store and Google Play payments are refunded in the store. |
| `/problems/billing-event-not-found` | 404 | No such billing event. |
| `/problems/billing-event-processed` | 409 | This event was already processed. |
| `/problems/email-is-personal` | 409 | This email has a Personal account, so it can't own a Business. |
| `/problems/owner-already-joined` | 409 | The Owner has already joined; there is no invite to resend. |
| `/problems/owner-not-joined` | 409 | The Owner hasn't joined yet; resend the Owner invite to a new email instead. |
| `/problems/email-unavailable` | 503 | The code could not be sent. Try again in a moment. |
| `/problems/rate-limited` | 429 | Too many requests. Try again later. |
| `about:blank` | 400 | The request is not valid. See `errors` for the fields |
| `about:blank` | 401 | No token, or it is expired or revoked |
| `about:blank` | 403 | Not allowed |
| `about:blank` | 500 | A bug or an outage. The log has the details |

Some errors carry more fields:

| Type | Extra fields |
| --- | --- |
| `device-limit` | `maxDevices`, `devices`, `pendingSignIn` |
| `plan-limit` | `limit` |
| `not-enough-seats` | `freeSeats`, `needed` (in Theja Admin: `inUse`, `requested`) |
| `account-not-found` after Google or Apple | `signUpToken`, `email`, and `displayName` when known; `invite.businessName` for an invited email, with `invite.inviteeName` when the invite has a name |
| `account-not-found` from `/email/start` | `invite.hasName` (true or false) for an invited email |
| `already-subscribed` | `source` |
| `member-suspended` | `reason`, when there is one |

## Automated tests

Docker must be running. The tests start their own MongoDB and use fake Razorpay and RevenueCat servers.
They need no keys and send no email.

```bash
./mvnw -B verify
```

One class, or one method:

```bash
./mvnw -B test -Dtest=BusinessBillingTests
```

```bash
./mvnw -B test -Dtest='LicenseTests#methodName'
```

Reports are in `target/surefire-reports`.

| Area | Test classes |
| --- | --- |
| Sign-in | `EmailSignInTests`, `SocialSignInTests`, `PendingSignInTests`, `ConsoleSignInTests`, `ConsoleTwoStepTests` |
| Devices, licenses, sync | `DeviceServiceTests`, `LicenseTests`, `LinkedAccountTests` |
| Business | `BusinessInviteTests`, `BusinessJoinTests`, `BusinessMemberTests`, `WorkspaceTests`, `PolicyTests`, `AuditTests` |
| Billing | `PersonalBillingTests`, `BusinessBillingTests`, `RazorpayWebhookTests`, `RevenueCatTests`, `ComplimentaryTests` |
| Deletion | `AccountDeletionTests`, `AppleRevocationTests`, `BusinessDeletionTests`, `AdminBusinessDeleteTests` |
| Theja Admin | `Admin…Tests`, `StaffTwoStepTests`, `TestAccountResetTests` |
| Startup and settings | `ProdProfileTests`, `TestProfileTests`, `RequiredProductionSettingsTests` |

If all tests fail at the start with "Could not find a valid Docker environment" or "operation not supported",
Docker is the problem, not the code. See [README.md](../README.md#rancher-desktop).
