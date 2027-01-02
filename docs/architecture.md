# Architecture

How the code is organised and why. For what each feature does, see [features.md](features.md).

## Packages

Base package: `app.dual.dual_license_server`. There is one package per area.

| Package | Owns | Main classes |
| --- | --- | --- |
| `auth` | Email codes, Google, Apple, console 2-step | `AuthService`, `EmailCodeService`, `SessionService`, `ConsoleTwoStepService` |
| `device` | Devices and the device limit | `DeviceService` |
| `license` | Signed licenses and the public key | `LicenseService` |
| `linkedaccount` | Linked accounts and sync | `LinkedAccountService` |
| `business` | Businesses, members, invites, workspaces, policy, audit | `BusinessService`, `MembershipService`, `WorkspaceService`, `BusinessLocks`, `AuditService` |
| `billing` | Plans, prices, subscriptions, webhooks, refunds | `PlanCatalog`, `SubscriptionService`, `WebhookService`, `RevenueCatWebhookService`, `RefundService`, `AutoRefundService` |
| `user` | Profile, account deletion, activity, product events | `AccountDeletionService` |
| `report` | Failed-site reports and the site support list | `SiteFailureController`, `SiteSupportController` |
| `notification` | Emails | `EmailNotificationListener`, `SmtpEmailSender`, `LoggingEmailSender` |
| `admin` | Everything under `/admin/v1` | `AdminAuthService`, `StaffAccess`, `Admin…Service` |
| `common` | Errors, security, rate limits, startup checks | `ErrorCode`, `TokenService`, `DataCipher`, `RequiredProductionSettings` |

## Layers

```mermaid
flowchart LR
  C["Controller"] --> S["Service"] --> R["Repository or MongoTemplate"]
  S --> M["MapStruct mapper"]
  S --> E["Event"] --> N["notification: email"]
```

- A **controller** holds the path, validation and API notes. It makes one service call. It never uses a repository.
- A **service** holds the rules.
- **DTOs** are records in `<area>/dto/request` and `<area>/dto/response`. Stored documents are never returned.
- A **mapper** in `<area>/mapper` turns a document into a response. Don't copy fields by hand.
- Nothing on a request path may block. No `.block()`, no `Thread.sleep`, no blocking client.

## Errors

1. Add a value to `common/exception/ErrorCode`: status, type, title and text.
2. Throw `new ApiException(ErrorCode.X)`. Add extra fields with `.with("name", value)`.
3. `GlobalExceptionHandler` turns it into JSON in the RFC 9457 `ProblemDetail` format.

```json
{ "type": "/problems/device-limit", "title": "Device limit reached", "status": 409,
  "detail": "Your plan's device limit is reached. Remove a device to sign in here." }
```

Apps should check `type`, not the text. A bad request body is 400 with an `errors` list of
`{field, message}`. An unknown failure is a plain 500, and only the log has the details.
All types are listed in [testing.md](testing.md#problem-types).

## Security

### Two kinds of token

| | User (app and Business console) | Theja staff |
| --- | --- | --- |
| API | `/v1/**` | `/admin/v1/**` |
| Access token | 15 minutes, `aud: app` | 10 minutes, `aud: admin` |
| Refresh token | 60 days, sent in the body | Session of 8 hours, 30 minutes idle, in an HttpOnly cookie |
| Stored in | `refresh_tokens` | `staff_sessions` |

- Both are ES256 JWTs. Each API refuses the other's token. A license is not an access token either.
- An access token is checked on every request against the database: device, user and Business
  membership must still be active. So a sign-out or suspension works at once.
- **Refresh tokens are used once.** Each refresh returns a new pair. If an old one is used again, all
  tokens of that device are revoked. The user gets a "signed out for safety" email if live tokens were lost.
- Only SHA-256 hashes of refresh tokens are stored.
- The staff cookie endpoints also need an allowed `Origin` and the header `X-Theja-Admin: 1`.

### Public paths

These need no user token. The list is `app.security` in `application.yaml`.

- `/v1/auth/**` (but logout needs a token)
- `/v1/account-deletion/**`
- `/v1/plans`
- `/v1/web/subscription` and its `/start`, `/verify`, `/handoff/verify`, `/quote`, `/change`, `/payment`, `/cancel` and `/logout` (the website's own 30-minute session; `/handoff` needs an access token)
- `GET /v1/business/invites/{token}`
- `/.well-known/jwks.json`
- `/v1/webhooks/razorpay` and `/v1/webhooks/revenuecat` (they check a signature or a secret header)
- `/dev/**`, which exists only with dev tools on
- Swagger UI and `/v3/api-docs`, except under `prod`

Staff sign-in under `/admin/v1/auth` is also open. `AdminSecurityConfig` handles `/admin/v1`.

### CORS

Only browsers use CORS. Allowed origins are in each profile file (`app.cors.allowed-origins`).
`/admin/v1` also allows cookies; `/v1` does not.

### Data protection

- Phone numbers and usernames are encrypted with AES-256-GCM (`DataCipher`).
- A keyed hash is stored next to workspace ones, to find duplicates.
- Email codes are stored only as a keyed hash.
- Passwords, cookies, chats and vault data are never sent to this server.

### Rate limits

`RateLimiter` counts in MongoDB (`rate_limits`). Over the limit is 429 with a `Retry-After` header.
The per-hour budgets are in `auth/SignInBudget`. For example: 5 codes per email, 100 per IP address.

## Events and emails

Emails are side effects, so they go through application events.

1. A service publishes an event, such as `UserSignedUpEvent` or `BillingEmailEvent`.
2. Inside a transaction it uses `TransactionalEventPublisher`. The event then runs only after commit.
3. `EmailNotificationListener` sends the email. A failure is logged and never fails the request.

Codes are different. They are sent **inside** the request, so a failure reaches the user as
503 `/problems/email-unavailable`.

`SmtpEmailSender` is used when `spring.mail.host` is set. Otherwise `LoggingEmailSender` only writes
debug lines, plus invite links under `local`. Templates are HTML files in `src/main/resources/templates`. `${key}` is replaced with an escaped value.

## Scheduled jobs

| When | What | Class |
| --- | --- | --- |
| Every 60 seconds | Reload plans from the database | `PlanCatalog` |
| Every hour, at minute 5 | Billing work (below) | `SubscriptionExpiryJob` |
| 02:00 IST | Save yesterday's totals to `daily_stats`. Also at startup if missing | `NightlyStatsJob` |
| 02:30 IST | Clean up deleted accounts: 28 days and 365 days | `SubscriptionExpiryJob` → `AccountDeletionService` |

The hourly billing job, in order:

1. End plans whose paid time is over.
2. End fixed complimentary plans and renew recurring ones.
3. Retry Razorpay cancels that failed.
4. Refresh store subscriptions past their end.
5. Retry failed webhooks from the last 3 days.
6. Fetch missing invoice links.
7. Drop seat changes nobody approved.

Separately, at the same minute, `AppleTokenService` retries revoking Apple tokens of deleted users.

MongoDB itself deletes short-lived data with TTL indexes: codes, tokens, tombstones and reports.
See [data retention](features.md#data-retention).

## Plans

`PlanCatalog` is the only source of plan limits.

- Plans live **only in the database**, in `plans`. Staff edit them in Theja Admin.
- They are kept in memory and reloaded every 60 seconds, and at once on the server that made the edit.
- `-1` means unlimited.
- A plan code is `<edition>_<name>`, such as `personal_free`, `personal_plus` or `business_pro`.
- Old codes (`free`, `plus`, `pro`, `business-free`, …) still work. They map to the new ones.
- An unknown code gets the free plan of its edition. With no free plan, nothing is allowed and an error is logged.
- `app.plans` in a yaml file can seed missing plans. Only the tests use it.

## Licenses

`POST /v1/licenses` returns a JWT the app can check **without internet**, using the public key.

| Claim | Meaning |
| --- | --- |
| `sub`, `did` | User and device |
| `ed`, `plan` | Edition and plan code |
| `lim` | Limits: `linkedAccounts`, `devices`, `desktop`, `sync`, `loginSync` |
| `pol` | Business policy. Only for Business members |
| `exp` | End of the current paid period. With no paid period: 7 days from now |
| `grace` | `exp` plus 7 days. The app may work offline until then |
| `iss`, `iat`, `jti` | Issuer, time issued, license id |

- The header says `typ: license+jwt`, so a license can't be used as an access token.
- A lifetime complimentary plan gets a license of 365 days.
- App Lock is not in `lim`. The app reads `appLock` from `GET /v1/me`.

## Database

- Indexes are declared on the document classes and created at startup.
- Sign-up, joining and plan changes use transactions, so MongoDB must be a replica set.
- Temporary transaction conflicts are retried, up to 3 tries in total.
- After launch with real users, data changes must go through versioned migrations.

## Rules to keep, and why

| Rule | Why |
| --- | --- |
| Limits are checked on the server | A changed app must not get more than its plan |
| Limits come from `PlanCatalog`, never from code | Staff can change them without a release |
| Over-limit items are locked, never deleted | A downgrade must not lose a customer's data |
| Check a webhook's signature on the raw body first | Anyone can call the URL |
| Store each webhook event once by its id | Providers send the same event again |
| Read RevenueCat's API, don't trust the event body | The API has the current state |
| A failed call to RevenueCat never downgrades a user | An outage must not take away a paid plan |
| Verify and webhook may come in any order | Both use a conditional update, so a payment applies once |
| Deleting an account works even if Razorpay is down | The cancel is retried every hour |
| Another user's id gives 404, not 403 | It must not show that the id exists |
| Unknown emails get the same 202 on website deletion and staff sign-in | It must not show who has an account |
| Deleted linked accounts stay as tombstones for 90 days | Other devices must learn about the delete |
| Secrets, tokens and codes never go in logs | Logs are read by more people. See the test-only exception in [testing.md](testing.md#test-accounts) |

More working rules are in [CLAUDE.md](../CLAUDE.md).
