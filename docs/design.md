# Dual App licensing server design

Exported 2026-12-16 from the [design doc](https://claude.ai/artifact/4smMg52Tk1xreoPiNzab5k). The doc is the source of truth; refresh this copy when it changes.

## Goals and scope

The server knows who the user is, which devices they use, what their plan allows, and the list of accounts they added, so a second device loads that list in one step. It never sees chats, passwords or sessions of the third-party apps, or vault media; those stay on the device.

- **Today:** Dual App is free, unlimited accounts, everything local, no sign-in.
- **After this:** users sign in, pick Free, Plus or Pro, and the app unlocks features from a signed license it can check offline.
- **Account list sync:** each added account's label, phone number or username, type, and domain (for custom sites) is saved to the user's profile and loaded on every device they sign in to.
- **Sign-in is required for every user, Free included.** After onboarding and permissions the app shows the sign-in screen; a user who is already signed in goes straight to the accounts list. Existing users sign in once after the update, and their local accounts upload to their profile.
- **Out of scope:** syncing chat sessions, cookies or vault media. The user still logs in to each app inside Dual App on each new device.

The website says "No sign-up" and "no online copy". Both need rewording: every user now has an account, and the account list is stored online (never chats or media).

## Tech stack

Spring Boot 4.2.0 (released 19 Nov 2026) with WebFlux and reactive MongoDB keeps every request non-blocking end to end. One blocking call (a blocking driver or SDK) would undo the point of WebFlux, so outbound calls use WebClient.

| Layer | Choice | Why |
| --- | --- | --- |
| Language | Java 25 (LTS) | Current long-term support release |
| Framework | Spring Boot 4.2 + Spring WebFlux (Reactor Netty) | Non-blocking HTTP |
| Security | Spring Security reactive + OAuth2 Resource Server (JWT) | Validates our access tokens on every request |
| Database | MongoDB 8 (Atlas or self-hosted replica set) via Spring Data MongoDB Reactive | Reactive driver; a replica set allows multi-document transactions |
| Short-lived data | MongoDB TTL indexes | Sign-in codes and rate-limit counters expire by themselves, so no Redis is needed |
| Schema changes | Indexes declared on the documents (`@Indexed`, `@CompoundIndex`, TTL, partial) and created at startup while there is no live data; versioned migrations again once live | Indexes tracked in code next to the data they serve |
| Code style | Lombok (constructors, loggers, builders on records) and MapStruct (entity → response mappers) | Less boilerplate; documents and DTOs stay records |
| Signing keys | ES256 key pair from a secret store (see Security) | Signs access and license tokens |
| Outbound calls | WebClient | RevenueCat, Razorpay, Google, Apple, email |
| Build | Maven | As you chose |
| Tests | JUnit 5, StepVerifier, Testcontainers (MongoDB) | Real database in tests |
| Ops | Docker image, GitHub Actions for build, test, image push and deploy | As you chose |
| Observability | Actuator, Micrometer, OpenTelemetry | Health, metrics, traces |

**GitHub Actions pipeline:** on every pull request run `mvn verify` with Testcontainers; on merge to `main` build the Docker image, push it to GitHub Container Registry, and deploy to the server. Secrets (Mongo URI, RevenueCat and Razorpay keys, signing key) live in GitHub environment secrets and the host's secret store, never in the repository. The build needs no secrets (Testcontainers, and a signing key the tests generate), so CI never gets production secrets; they go only to the container at `docker run`. Committed config is safe by default: dev tools off, no mail host (no real email from local runs), and `app.jwt.issuer` required under prod (`APP_JWT_ISSUER`, `http://localhost:8080` elsewhere).

**Environments.** Local runs use no profile. The test server runs with profile `test` and production with `prod`. Both deployed profiles fail startup naming any missing required setting, never use random keys or the logging email sender, and keep their non-secret values (site URL, email links, CORS origins, admin email domain, secure admin cookie) in `application-test.yaml` and `application-prod.yaml`, which an env var overrides. Only two things differ: the test server serves Swagger UI and `/v3/api-docs` and may turn on dev tools; production does neither.

Sources: [Spring Boot release lines](https://endoflife.date/spring-boot), [Spring Boot 4.1.2 announcement](https://spring.io/blog/2026/10/23/spring-boot-4-1-2-available-now/).

## Backend architecture

```mermaid
flowchart TB
  subgraph Clients["Dual App clients (Android, iPhone/iPad, macOS, Windows)"]
  end
  subgraph Server["Licensing server: Spring Boot 4.2 + WebFlux, in Docker"]
    Auth["Auth: sign-in, tokens"]
    Devices["Devices: register, limits"]
    Licenses["Licenses: plans, signed tokens"]
    Billing["Billing: RevenueCat, Razorpay"]
    Accounts["Account sync: label, number, type"]
    User["User: profile, deletion"]
  end
  Mongo[("MongoDB: users, accounts, licenses")]
  Secrets["Secret manager: signing and data keys"]
  subgraph Outside["Outside services"]
    RC["RevenueCat (Play + App Store)"]
    RZP["Razorpay (desktop + web)"]
    IdP["Google, Apple sign-in keys"]
    Mail["Email sender (sign-in codes)"]
  end
  Clients <-->|"HTTPS, JSON, /v1, access token"| Server
  Clients -->|"store purchases via RevenueCat SDK"| RC
  Server --> Mongo
  Server --> Secrets
  Server <-->|"check purchases, webhooks, send codes"| Outside
```

One Spring Boot service sits between the apps and the stores. The Licenses module is the heart of it: it turns a verified purchase into a short-lived signed token that each app checks by itself, offline.

## App architecture

```mermaid
flowchart TB
  Screens["Screens: Onboarding, PIN unlock, Sign in, Upgrade, Accounts list, Add account, Web view tabs, Vault, Settings"]
  VM["View models: session, plan and entitlements, account list, vault, open tab"]
  subgraph Services
    AuthS["AuthService: sign-in, refresh, tokens in Keystore"]
    Lic["LicenseVerifier: ES256 check offline, applies entitlements"]
    Repo["AccountsRepo: saves locally first, then syncs"]
    Pur["PurchaseService: RevenueCat SDK; Razorpay on desktop"]
    Api["ApiClient: HTTPS, pinning, retry, 401 refresh"]
    Web["WebViewManager: one isolated session per account"]
  end
  subgraph Storage["On-device storage"]
    Sec["Secure storage (Keychain/Keystore): tokens, license, device ID"]
    DB["Local database: accounts, settings"]
    Vault["Vault files: encrypted media"]
    Prof["Web view profiles: cookies per account"]
  end
  Screens --> VM --> Services --> Storage
  Services --> LS["Licensing server"]
  Services --> RC["RevenueCat"]
  Services --> RZP["Razorpay"]
  Services --> Sites["Account websites"]
```

The same layers apply on Android, iOS, macOS and Windows. Screens never call the network directly; services do, and every secret stays in Keychain or Keystore.

## Authentication

Sign-in is passwordless: an emailed 6-digit code, Sign in with Google, or Sign in with Apple. No passwords means no password storage, resets or breach risk. Apple requires Sign in with Apple on iOS whenever Google sign-in is offered.

1. **Start:** the app calls `POST /v1/auth/email/start` with the email and an intent, `SIGN_IN` or `SIGN_UP` (separate screens in the app). After the rate limits (5 sends per hour per email, 100 per IP), `SIGN_IN` for an email with no account returns 404 `/problems/account-not-found` and `SIGN_UP` for an email that has one returns 409 `/problems/account-exists`, without sending a code. Otherwise the server stores a hashed code with the intent in MongoDB with a 10-minute TTL and emails it before answering; if the email cannot be sent the code is deleted and the answer is 503 `/problems/email-unavailable`. Verifying creates an account only for a `SIGN_UP` code. (Change `email-sign-up-intent`.)
2. **Verify:** `POST /v1/auth/email/verify` with the code (5 tries), or `POST /v1/auth/oauth/{google|apple}` with the provider's ID token (checked against the provider's published keys) and the same intent. A user is created only by `SIGN_UP`; signing in never creates one.
   - Google/Apple `SIGN_IN` finds the user by provider identity, else links to the user with the same verified email. With no user it returns 404 `/problems/account-not-found`, writes nothing, and includes a `signUpToken` (random, stored hashed with provider, subject and email, 10 minutes, single use) when the token carried a verified email; `POST /v1/auth/oauth/sign-up {signUpToken, device}` then creates the account and signs in.
   - Google/Apple `SIGN_UP` for an existing user (same identity or verified email) returns 409 `/problems/account-exists`. A first Apple sign-up without an email returns 422 `/problems/email-required`: every user has an email.
   - Every sign-up needs a `displayName` (trimmed, 1 to 80 characters), else 400 with a `displayName` field error: email sign-up sends it to `/email/verify` (the code stays usable after a 400); Google/Apple sign-up and `/oauth/sign-up` use the request's name, else Google's `name` claim (kept in the sign-up token). Apple sends no name, so the app sends it. When the request has no name and the email has a pending Owner invite, the name given at onboarding is used (before Google's). Users start with edition `PERSONAL`.
3. **Register the device** in the same call: a device ID made on first install and kept in Keychain or Android Keystore, plus platform, model, app version and OS version.
4. **Tokens back:** an access token (JWT, ES256, 15 minutes; claims include `plan` and `ed`, the edition, plus `biz` (Business id) and `brole` (Business role, when set) for Business members) and a refresh token (random 256-bit, stored only as a SHA-256 hash, 60 days, tied to that device).
5. **Refresh:** `POST /v1/auth/refresh` returns a new pair and retires the old refresh token. If a retired token is used again, the whole token family for that device is revoked and the user must sign in again (theft signal); when that revokes live tokens, the user gets the "signed out for safety" email (after commit).
6. **Sign out / remove device:** revokes that device's refresh tokens and frees a device slot.

Every user signs in once per device, right after onboarding and permissions. There is no skip button; Free users sign in too, which is what lets their account list follow them to a new device.

**Emails.** `notification.SmtpEmailSender` sends over SMTP (`spring.mail.*`; username and password from `SPRING_MAIL_USERNAME` and `SPRING_MAIL_PASSWORD`) whenever `spring.mail.host` is set; with it blank (tests) the logging sender is used, and under `prod` a blank host or `app.mail.from` stops startup. Each email is a template in `src/main/resources/templates/` (sign-in-code, welcome, new-device, member-invite, business-owner-invite, signed-out-for-safety, account-deleted, staff-invite, business-deletion-request, business-deletion-cancelled, business-deletion-code): the file is read once and each `${key}` is replaced by its HTML-escaped value, no template engine. Shared values come from `app.mail` (from, logo-url, support-url, privacy-url, terms-url, open-app-url, download-url, devices-url, pricing-url, console-url, site-url, support-email) plus `${year}`. A missing value fails that send and logs the template and key, never the values. Invites with a Business role (OWNER, ADMIN, BILLING) link to `<console-url>/invite/<token>` with console wording; the others (plain members, workspace MANAGERs and MEMBERs) to `<site-url>/invite/?token=<token>`. The staff invite names the role and who sent it and links to `<site-url>/admin`. A Business deletion request, and its cancellation, goes to `app.mail.support-email` (`APP_MAIL_SUPPORT_EMAIL`; none when empty). The sign-in code is sent within the request (503 for users, only logged for staff); every other email goes after commit and a failure is only logged.

**Account deletion.** `POST /v1/me/deletion/start` emails a 6-digit code (kept apart from sign-in codes, `delete:` prefix; same lifetime, tries and limits); `POST /v1/me/deletion/confirm {code}` deletes at once. A Business Owner is 409 `/problems/owner-must-transfer`; a member is first removed through the Business removal path (seat freed, workspace roles removed, app devices wiped; workspace linked accounts stay). Then every device and refresh token is revoked; Personal linked accounts, `linked_account_devices`, identities, pending sign-ins, sign-up tokens and `user_activity_days` are deleted and `site_failures.userId` is set to null. The user stays as a tombstone: status DELETED, `deletedAt`, personal fields cleared; id, createdAt, edition and planCode kept. A daily job (02:30 IST) first removes the person from what stays, `app.retention.redact-after-days` (28) after `deletedAt` (then every night for billing events received since the last run, `redactedAt`): email, phone, name and UPI id in the payloads of `billing_events` naming the user or their subscriptions or payments become `[redacted]`, and in `audit_events` the user's name becomes "Deleted user" and their IP is removed. The same job removes the tombstone and its devices `app.retention.deleted-account-days` (365) after `deletedAt`; payments, subscriptions and refunds stay with the user's id. A DELETED user can never sign in or refresh, and the email can sign up again as a new account. The account-deleted email goes to the old address after commit. Theja Admin OWNER can do the same with `DELETE /admin/v1/users/{id} {reason, totpCode}` (step-up), audited `user.delete` with the email masked. The website's "Delete my account" page (not built here), for people who no longer have the app, needs no sign-in: `POST /v1/account-deletion/start {email}` answers 202 whether or not the account exists (same code and limits, counted for unknown emails too); `/verify {email, code}` returns a summary (plan, billing source, linked accounts, devices) and a `deletionToken` (single use, 10 minutes, stored hashed in `account_deletion_tokens`), with an unknown email answered like a wrong code and an Owner 409; `/confirm {deletionToken}` uses it up atomically and runs the same deletion (401 `/problems/invalid-deletion-token`).

**Console 2-step sign-in.** Optional per person. From a console session, `POST /v1/me/console-2fa/setup` returns `{otpauthUri, secret}` (issuer "Dual App Console"; the secret is encrypted on `users`), `/enable {code}` turns it on and `/disable {code}` off (409 `/problems/console-2fa-enabled` for setup while on; 403 `/problems/console-only` outside the console). When it is on, console email verify answers `{next: "TOTP", pendingToken}` (stored hashed in `console_totp_pending`, 5 minutes, single use, 5 wrong codes) and `POST /v1/auth/console/totp {pendingToken, code}` returns the tokens; a wrong code is 401 `/problems/invalid-totp`. It uses the same RFC 6238 `Totp` as Theja Admin, with a replay guard (`consoleTotpLastStep`). App sign-in never asks. `GET /v1/me` shows `console2fa` for Business members. Theja Admin OWNER and SUPPORT reset it with `POST /admin/v1/users/{id}/console-2fa/reset {reason}`, audited.

**Product events.** `product_events` keeps at most one row per user, type and IST day: `UPGRADE_VIEWED` from `POST /v1/events/upgrade-viewed {source}` (LIMIT_SHEET, SETTINGS, ACCOUNTS_BANNER or PLANS; 204; 60 per hour per user), and `DEVICE_LIMIT_HIT` and `PLAN_LIMIT_HIT` (source DEVICES, LINKED_ACCOUNTS, WORKSPACE_LINKED_ACCOUNTS or WORKSPACES) wherever the 409 `/problems/device-limit` or `/problems/plan-limit` is returned. A failed write is only logged and never fails the request.

## Sign-in and app-start flow

```mermaid
flowchart LR
  Open["App opens"] --> Onb["Onboarding and permissions"] --> Q{"Signed in?"}
  Q -- yes --> Unlock["Unlock: PIN or biometrics"] --> Check["Check license (refreshed when online)"] --> List["Accounts list (synced list loaded)"]
  Q -- no --> SignIn["Sign in: email code, Google or Apple"] --> Srv["Server checks identity, device limit"]
  Srv -- ok --> List
  Srv -- full --> Limit["Device limit reached: remove one, try again"]
```

Offline, the app skips the refresh and opens with the saved license and list. On a new device the list arrives already filled; the user taps each account once to log in inside that site.

## Licensing model

The app unlocks features from a signed license token, not from a live server call, so it keeps working offline and the server is never on the critical path of opening a chat.

**Plans and entitlements.** A plan is a named bundle of entitlements. The app checks entitlements, never plan names or prices, so plans can change without an app update. Prices below are India launch prices and may change; the Play Store and App Store set local prices in other countries, not our server.

| Plan | Price (India) | maxLinkedAccounts | sync | desktop | login sync | max\_devices |
| --- | --- | --- | --- | --- | --- | --- |
| Free | ₹0 | 2 | yes | yes | no | 1 |
| Plus | ₹50 per month (period to confirm) | 4 | yes | yes | yes | unlimited |
| Pro | ₹149 per month (period to confirm) | unlimited | yes | yes | yes | unlimited |
| Lifetime (later) | to decide | unlimited | yes | yes | to decide | 3 |

The limits in this table are launch values only. The limits that apply come only from the plan in the `plans` collection, edited in Theja Admin (-1 = unlimited); none are hard-coded. An unknown plan code gets the edition's free plan, and with no free plan stored nothing is allowed.

The same plan codes (`free`, `plus`, `pro`) are the plan codes for Razorpay, and RevenueCat entitlement lookup keys map to them through `app.revenuecat.entitlements` (default `personal_plus` → `plus`, `personal_pro` → `pro`), so a purchase from any store maps to one plan.

**The license token.** A compact JWT signed with ES256 by the server's private key (see Security). The app ships the public keys (and can refresh them from `/.well-known/jwks.json`) and verifies the signature locally. Claims:

- Header: `alg` ES256, `typ` `license+jwt`, `kid` (the same key and `kid` as access tokens; the API refuses a `license+jwt` token as a bearer token).
- Claims: `iss`, `sub` user ID, `did` device ID, `ed` edition, `plan`, `lim` (`linkedAccounts`, `devices` as numbers with -1 = unlimited; `desktop`, `sync`, `loginSync`), `pol` (Business members only: `requireLock`, `allowedTypes`), `iat`, `exp` = `iat` + `app.license.valid-for` (7 days), `grace` = `exp` + `app.license.grace` (14 days, epoch seconds), `jti`.
- Every issued license is recorded in `licenses` for audit only (removed 90 days after `exp`); the app never asks the server whether a license is valid.

**Lifecycle.**

1. After sign-in or purchase the app calls `POST /v1/licenses` (access token, no body; the device limit was already checked at sign-in). The server uses the user's plan and edition from the database and returns `{license, plan, limits, expiresAt, graceUntil, serverTime}`; 60 calls per hour per device.
2. The app calls the same endpoint once a day when online to renew the token.
3. Offline, the token stays valid until `exp`, then shows a soft warning until `grace` ends, then falls back to Free features. Nothing is deleted; extra accounts become read-only or hidden until the license returns.
4. When a subscription lapses or is refunded, the next refresh returns a Free token.
5. The device limit is enforced only at sign-in (409 `/problems/device-limit` there, listing devices to remove); the license call never returns 409.

## How the apps trust tokens and users

The app handles two tokens differently: it only carries the access token, but it checks the license token itself. Proving a user is genuine happens on the server, at sign-in and at every refresh.

**Access token (for API calls).** The app never decodes it. It stores it in Keychain or Android Keystore and sends it as `Authorization: Bearer`. The server checks the signature, expiry, issuer and that the device is not revoked. A `401` makes the app call refresh once; if that fails, it signs out.

**License token (for unlocking features).** The app checks it on every launch, offline:

1. Signature: ES256 against the public key built into the app (plus keys fetched from `/.well-known/jwks.json`, chosen by `kid`). A wrong signature means Free.
2. Device: `did` must equal this install's device ID from secure storage.
3. Time: `now` before `exp` = full plan; between `exp` and `grace` = plan plus a "connect to renew" banner; after `grace` = Free.
4. Clock: if the device clock is earlier than the last server time the app saw, treat the token as expired.
5. Apply the limits in `lim`: `linkedAccounts`, `devices`, `desktop`, `sync`, `loginSync`.

**Genuine user and genuine app (server side).**

- **Identity:** the email code proves the user owns the inbox; Google and Apple ID tokens are verified against those providers' public keys, audience and expiry.
- **Device binding:** refresh tokens and licenses are tied to one device ID; a reused refresh token revokes that device's session.
- **Genuine app:** Play Integrity on Android and App Attest on iOS at sign-in and license activation. A failed check gives a 24-hour license instead of 7 days and is logged; it does not block, since the checks can fail on honest devices.
- **Genuine purchase:** the server never trusts the app's word that a purchase happened. It asks RevenueCat (mobile) or Razorpay (web) directly before issuing a paid license.
- **Limits on the server too:** the server refuses to save a 5th account for a Plus user, so a patched app cannot sync more accounts than the plan allows.

## Synced account list

When a signed-in user adds an account, the app saves it locally and sends a small record to the server; on a new device, signing in loads the whole list in one call, so the user only has to log in inside each app.

**Saved per account**

| Field | Example | Notes |
| --- | --- | --- |
| id | UUID made by the app | Same ID on every device |
| label | "Work WhatsApp" | The name the user typed (trimmed, 1 to 60 characters) |
| identifier | +91 98xxxxxx10, or a username | Optional; encrypted on the server (below) |
| type | WHATSAPP, INSTAGRAM, FACEBOOK, TELEGRAM, CUSTOM | From the Add account picker |
| domain | example.com | Required for CUSTOM, refused for other types; lower-case host only (max 253) |
| color, order | #064734, 2 | So the list looks the same everywhere; color optional, `#RRGGBB` |
| createdAt, updatedAt, version | timestamps, number | Conflict handling |
| deletedAt | timestamp or empty | Soft delete so removals reach other devices; the tombstone is removed 90 days later |

**Not saved, ever:** passwords, OTPs, cookies, web-view sessions, chats, contacts, vault media.

**Flow**

1. Add account on device A → saved locally at once → `PUT /v1/linked-accounts/{id}` in the background (retried when back online).
2. Creating a new id checks the plan's `max-linked-accounts` against the user's live items; over the limit returns `409` `/problems/plan-limit` with `limit`, and the app shows the upgrade sheet. The limit applies only to creating.
3. Sign in on device B → `GET /v1/linked-accounts` → the live list by `order` (`full: true`) appears with each account marked "Log in needed".
4. On each app open (and when returning to the app) the app calls `GET /v1/linked-accounts?since=<serverTime of the last sync>` to pick up changes from other devices, deleted items included as `{id, version, deletedAt}` (`full: false`). A `since` older than 90 days (tombstones may be gone) returns the full live list with `full: true`.
5. Conflicts: an update applies only if its `version` is greater than the stored one; otherwise the server returns its stored copy unchanged and the app adopts it. Deletes win: a deleted item is returned as its tombstone and never comes back. `DELETE /v1/linked-accounts/{id}` sets `deletedAt` and raises `version`; `PUT /v1/linked-accounts/order` sets positions. Another user's id is always `404`. Writes: 600 per hour per user.
6. Downgrade (Pro to Plus): nothing is deleted and existing items can still be updated. The first 4 accounts by order stay usable; the rest show as locked until the user upgrades or removes some.

**Privacy of phone numbers.** The identifier is encrypted with AES-256-GCM in the server before it reaches MongoDB, with a random 12-byte IV per value, stored as `v1:` + base64(iv + ciphertext + tag) so the key can be rotated later; the API returns it decrypted only to its owner. The key is `app.data-key` (env `APP_DATA_KEY`, base64 of 32 bytes); under `prod` a missing key stops startup. A settings switch, "Sync linked accounts", is on by default for signed-in users and can be turned off, which deletes the server copy (`DELETE /v1/linked-accounts`). Account deletion also deletes the user's Personal linked accounts.

## Business edition

Dual App has two editions: Personal and Business. A Business is a company (often an agency) that Theja sets up by hand; its people are members, and each member who uses Dual App takes one seat (Billing members use only the console and take none). One email is either Personal or Business, never both, and a user belongs to at most one Business. Workspaces (below) hold each customer's linked accounts; Business operations (below) cover policy, members' devices, the audit log and stats.

- **Plans:** `business-free`, `business-plus`, `business-pro`. Their limits (devices, workspaces, linked accounts per workspace, included seats, desktop, sync, login sync) come only from the plan in the `plans` collection; there are no per-Business limits. The personal `max-linked-accounts` does not apply. A member's `planCode` is set to the Business's plan when they join, so device limits, the `plan` claim and licenses come from it (a later plan change must update the members).
- **Roles:** each member has at most one Business role: OWNER (exactly one), ADMIN, BILLING, or none. The server checks the role on every `/v1/business` call and takes the Business from the caller's membership, never from the URL: too low is 403 `/problems/business-role-required`, another Business's member or invite is 404. Only the Owner grants or removes ADMIN and BILLING; OWNER changes only by `POST /v1/business/transfer-owner` (to an active Admin or Billing member, else 409 `/problems/invalid-transfer-target`); the Owner can't be changed, suspended or removed (409 `/problems/owner-change-not-allowed`); Admins can't act on other Admins.
- **Onboarding (temporary):** `POST /dev/businesses` exists only with `app.dev-tools.enabled=true`, which stops startup under `prod`. It creates the Business (ACTIVE, always on the free plan; the Owner picks and pays for another in the console) and an OWNER invite with the Owner's name (409 `/problems/email-in-use` if the owner email has an account) and emails the link (`BusinessOwnerInvitedEvent`). Theja Admin replaces it.
- **Invites:** members join only by invite. `POST /v1/business/invites` (Owner or Admin; ADMIN and BILLING only by the Owner) takes 1 to 50 emails; a Personal user's email or any Business member's is refused per email (`EMAIL_IS_PERSONAL`, `ALREADY_MEMBER`) while the rest go out. Seats: members with `usesSeat` (suspended ones too) plus pending invites plus the new ones must fit in the seats (`included-seats` for business-free), else the whole request is 409 `/problems/not-enough-seats` with `freeSeats` and `needed`. BILLING invites take no seat. An invite may carry `workspaceRoles`, given on join (workspaces archived meanwhile are skipped). Re-inviting a pending email replaces its token and roles and resets the 7 days; `POST /v1/business/invites/{id}/resend` does it keeping the roles. Invites store only hashes of the email and token (plus the encrypted email); joining marks them used so the public preview (`GET /v1/business/invites/{token}`) can say USED. `MemberInvitedEvent` sends the email.
- **Joining:** a sign-up (email code, Google, Apple or `/v1/auth/oauth/sign-up`) whose verified email has a pending invite creates a BUSINESS user with `businessId`, the Business plan and a member row (role from the invite), and uses up the invite, in one transaction. A suspended Business is 403 `/problems/business-suspended`. An expired invite is ignored, except 410 `/problems/invite-expired` when the request carries its `inviteToken`. Removed members are disabled; when one is invited again, signing in or up re-activates that same user.
- **Member sign-in rules:** a suspended member gets 403 `/problems/member-suspended` (with `reason`) at sign-in and refresh; a suspended Business gets 403 `/problems/business-suspended` for all its members, and the access-token check refuses them with the same types. Suspending revokes the member's devices; removing deletes the membership, wipes the app devices, revokes all devices and disables the user, freeing the seat.
- **Console sign-in:** the console uses the email-code endpoints with `client: CONSOLE`. Only active Owner, Admin and Billing members and MANAGERs of a non-archived workspace of a non-suspended Business get a code or sign in; `SIGN_UP` is allowed only with a pending invite that gives one of those (verify needs its `inviteToken`) and joins like the app sign-up; everyone else, unknown emails included, gets the same 403 `/problems/not-business-admin`. The console signs in on a device with platform `WEB`, which never counts toward the device limit and never gets a license (403 `/problems/no-license-for-web`); app sign-ins can't use `WEB`. No Google or Apple for the console.
- **Deletion:** the Owner gets a code by email with `POST /v1/business/deletion-request/code` (its own `delete-business:` purpose; lifetime, tries and limits as for account deletion), then asks with `POST /v1/business/deletion-request {reason, code}` (reason 5 to 500; 204; once, else 409 `/problems/deletion-already-requested`; audited `business.deletion-request`; support is emailed after commit). `DELETE /v1/business/deletion-request` cancels a pending request (204; else 409 `/problems/no-deletion-request`; audited `business.deletion-cancel`; support is emailed). `GET /v1/business` shows `deletionRequestedAt`. Nothing is removed until Theja deletes it (see Theja Admin). A DELETED Business is refused like a suspended one with 403 `/problems/business-deleted`, though after a delete no member is left to see it: former members get the removed-member answer.
- **What Dual App sees:** the access token has `ed`, `biz` and `brole`; `/v1/me` has `business`; licenses carry the Business plan; `GET /v1/linked-accounts` returns the member's workspace linked accounts (see Workspaces), while personal writes are 403 `/problems/personal-only`. Billing members are refused in Dual App: app sign-in and app refresh are 403 `/problems/console-only`; becoming Billing frees the seat, removes workspace roles and signs out app devices; leaving Billing (or becoming Owner) needs a free seat. An Owner or Admin without a seat gets 403 `/problems/no-seat` at app sign-in, refresh and license; the Owner (`PATCH /v1/business/members/{userId}/seat`) or Theja Admin (`PATCH /admin/v1/businesses/{id}/members/{userId}/seat`) gives or takes it, audited `member.seat-change`.

### Workspaces

A workspace is one customer of a Business (an agency's client). It holds that customer's linked accounts (the UI calls them "accounts"), which belong to the workspace, not to a person, so they stay when a member leaves.

- **Roles:** a member may have one workspace role per workspace: MANAGER (adds, renames and removes the workspace's linked accounts and adds or removes its members; uses them) or MEMBER (uses them in Dual App). Owners and Admins see and manage every workspace through their Business role, without a workspace role. Billing sees no workspaces and can't get workspace roles (409 `/problems/invalid-workspace-member`, also for suspended members). A MANAGER manages only their workspaces; MEMBER and Billing get 403 `/problems/business-role-required`; another Business's workspace is 404 `/problems/workspace-not-found`.
- **Limits:** non-archived workspaces within `max-workspaces`, live linked accounts per workspace within `max-linked-accounts-per-workspace` (from the plan only; -1 unlimited). Over a limit, creating (or restoring) is 409 `/problems/plan-limit` with `limit`; nothing is deleted when limits go down.
- **Workspaces:** names are unique among the Business's non-archived workspaces (case ignored, 409 `/problems/workspace-name-taken`). `allowedTypes` limits the types that can be added (409 `/problems/type-not-allowed`); narrowing it keeps existing linked accounts. Archiving hides a workspace and its linked accounts from members; restoring is allowed within 30 days (409 `/problems/restore-window-passed`) and within the limit. Deleting archived workspaces after 30 days comes later.
- **Linked accounts:** the server creates the id; identifiers are encrypted, with an HMAC (key derived from the data key) of the normalised identifier so a duplicate in the same workspace is refused (409 `/problems/duplicate-identifier`; checked in the service, a rare race is accepted). Edits raise `version`; deletes leave a tombstone, like Personal. Managers can add from the console or from Dual App.
- **Sync:** for a Business member `GET /v1/linked-accounts` returns the linked accounts of every non-archived workspace they can use (Owner and Admin: all), each with `workspaceId`, plus `workspaces` (`id`, `name`, `color`, `myRole`, `linkedAccountCount`). Every change to a member's workspace access (role added, changed or removed, a workspace of theirs archived or restored, Business role changed) sets their `accessChangedAt`; a sync whose `since` is not after it gets the full list (`full: true`), so lost access disappears on the device.
- **Members:** removing a member deletes their workspace roles; suspending keeps them. `GET /v1/business/members` shows each member's workspace roles.

### Business operations

Owners and Admins ("admins") run the Business from the console; Billing and plain members get 403 `/problems/business-role-required`.

- **Policy:** `Business.policy` (defaults when missing): `requireLock` (false; can be turned on only when the plan has App Lock, else 400, and applies only while it does; `planAllowsAppLock` says so), `allowedTypes` (all), `maxDevicesPerMember` (null = the plan's limit; 1 or more and within the plan's limit, else 400). A workspace linked account needs its type in the Business's and the workspace's allowed types (409 `/problems/type-not-allowed`); workspace types must be a subset of the Business's (400; a new workspace without types gets the Business's). A member's device limit is the smaller of the plan's and `maxDevicesPerMember` (the usual 409 `/problems/device-limit`). Members get `pol` in licenses and `business.policy` in `/v1/me`. Narrowing the policy changes nothing that exists and signs nobody out.
- **Members' devices:** `GET /v1/business/members/{userId}` shows profile, workspace roles, app devices (wiped ones until they receive the wipe) and the device limit. Admins sign a member out of one device (as `DELETE /v1/devices/{id}`) or all app devices (console sessions stay). Nobody acts on the Owner except the Owner on themself (409 `/problems/owner-change-not-allowed`); Admins don't act on other Admins (403).
- **Remote wipe:** `POST /v1/business/members/{userId}/wipe` sets `wipeRequestedAt` on each active app device and revokes it with its refresh tokens; the member stays. A refresh with a token issued before the wipe is 403 `/problems/device-wiped` (the first one sets `wipeDeliveredAt`); Dual App then deletes the Business's data. Removing a member also wipes; suspending doesn't. Signing in again from the same install works.
- **Devices using a linked account:** Dual App calls `PUT` or `DELETE /v1/linked-accounts/{id}/device` when a workspace login is set up on or removed from the device (Business members who can use it; WEB is 400; idempotent). Rows go when the device is revoked or wiped and when the linked account is deleted. Workspace linked-account responses show `devicesUsing`.
- **Audit log:** `audit_events` is append-only (never deleted, no TTL; updated only to remove a deleted user's name and IP). Each Business write (invite.send, invite.revoke, member.join, member.role-change, member.suspend, member.resume, member.remove, member.sign-out-all, member.device-sign-out, member.wipe, owner.transfer, business.update, policy.update, workspace.create, workspace.update, workspace.archive, workspace.restore, workspace.member-set, workspace.member-remove, account.add, account.update, account.remove) records actor, role (Business role, else workspace role, else MEMBER), target, workspace, small `details` (labels only: never identifiers, codes or tokens; invite emails masked), `reason`, device label ("Dual App · Android", or the console's reported browser and OS) and IP, in the same flow, so a failed audit write fails the request. `GET /v1/business/audit` lists the last 365 days newest first (filters `userId` = actor or target, `action`, `workspaceId`, `q` on actor name and target label, `from`, `to`; `page` from 0, `size` up to 100; with `total`). `GET /v1/business/audit/export` gives the same as CSV (at most 10,000 rows; 10 per hour per Business).
- **Stats:** `GET /v1/business/stats` computes seats, workspaces, linked accounts (total, added in 30 days), active members (today, 7 days, per day for 30 days, from `user_activity_days`, IST days), signed-in app devices and per-workspace usage, live per request.

## Theja Admin

Theja Admin is Theja's internal console at `/admin/v1` (`admin` package). Staff are Theja employees, never `users` documents. Roles: OWNER, SUPPORT, FINANCE, VIEWER; status INVITED, ACTIVE or DISABLED. Config `app.admin`: `allowed-domain` (staff email domains, comma-separated, required under prod; the bootstrap Owner's must be one of them), `bootstrap-owner-email` (optional). Theja Admin is the protected path `/admin` of the one site (website, Business console and Theja Admin), so there is no admin address or IP list of its own; staff invites link to `<app.mail.site-url>/admin` (`APP_MAIL_SITE_URL`, required under prod).

- **Sign-in:** `POST /admin/v1/auth/email/start {email}` always answers 202 the same way; it emails a 6-digit code (10 minutes, 5 tries; 100 per hour per IP, 5 per email) only to INVITED or ACTIVE staff in `allowed-domain`. Staff codes reuse the user code storage, pepper and email but are keyed and bound under `staff:`, so a staff code never works on `/v1` and a user code never works here. `POST /admin/v1/auth/email/verify {email, code}` (401 `/problems/invalid-code`; unknown and DISABLED staff 403 `/problems/admin-not-staff`) returns a `pendingToken` (5 minutes, single use, stored hashed) and `next: TOTP`, or for staff without an authenticator `next: CHOOSE` with a new TOTP secret (`otpauthUri`, `secret`; kept encrypted on the pending sign-in, active only after a good code). They enrol with `/totp` or continue without one with `POST /admin/v1/auth/skip-totp {pendingToken}`; with `app.admin.require-totp` (default false) `next` is `ENROLL` and skipping is 403 `/problems/totp-enrolment-required`. `POST /admin/v1/auth/totp` checks the code (RFC 6238: SHA1, 6 digits, 30 s, one step either side; a step is accepted once, for sign-in and step-up alike) and starts a session; the first good code, or skipping, makes INVITED staff ACTIVE. Wrong codes are 401 `/problems/invalid-totp` and the fifth ends the pending sign-in. Sign-in, TOTP and refresh are rate-limited per IP. While no OWNER exists, asking for a code for `bootstrap-owner-email` creates an INVITED OWNER; nothing else creates staff except an Owner's invite.
- **Tokens and sessions:** admin access tokens are ES256 with the access-token key, `aud: admin`, `sub` the staff id, `role` and `sid`, 10 minutes. User access tokens carry `aud: app`; each API refuses the other audience (401). A session (`staff_sessions`) lasts 8 hours and ends after 30 minutes without a refresh or at logout; `POST /admin/v1/auth/refresh` rotates the refresh token (401 `/problems/admin-session-expired` otherwise); `POST /admin/v1/auth/logout` ends it. Theja Admin is a browser page (`<site>/admin`), so the refresh token is never in a response body: `/totp` and `/refresh` set it as a cookie `__Secure-theja_admin_rt` (`theja_admin_rt` when `app.admin.cookie-secure` is false, default true), HttpOnly, Secure, `SameSite=Strict`, `Path=/admin/v1/auth`, no `Domain`, `Max-Age` up to the session's 8-hour end. The body carries the access token and `accessTokenExpiresAt`; the page keeps the access token in memory only and refreshes about a minute early. Refresh and logout take no body and read the cookie; both need an `Origin` in `app.cors.allowed-origins` and the header `X-Theja-Admin: 1` (it forces a CORS preflight), otherwise 403 `/problems/forbidden`. A refresh with no, unknown or ended session is 401 and clears the cookie; logout is always 204 and clears it. CORS for `/admin/v1/**` allows credentials (same explicit origins, headers `Authorization`, `Content-Type`, `X-Theja-Admin`, exposes `Retry-After`); everything else keeps `allow-credentials: false`. The site and the API share a site (`theja.in`), so the Strict cookie goes with the page's `fetch(..., { credentials: "include" })`; in production `APP_CORS_ALLOWED_ORIGINS` must include the site origin (e.g. `https://dualapp.theja.in`). Every admin request checks that the session is live and the staff member ACTIVE, and roles are read from `staff` on each call.
- **Roles and step-up:** each endpoint names its roles (403 `/problems/admin-role-required`). Revealing an identifier, changing, disabling or removing staff and refunding a payment need a current TOTP code in the body (401 `/problems/step-up-required`). Staff without an authenticator send an emailed code instead (`POST /admin/v1/auth/step-up/email`: 10 minutes, 5 tries, single use, 5 per hour; prefix `staff-step-up:`). In My security (`/admin/v1/me`) staff see their sessions and add, replace or remove their authenticator, where the emailed code always works; an OWNER can reset a colleague's, which ends their sessions and emails them. With `allowed-ips` set, other addresses get 403 `/problems/admin-ip-not-allowed` on every `/admin/v1` path.
- **Reasons and audit:** every admin write (not auth) needs `reason` (5 to 500 characters, else 400) and records an `audit_events` entry with `actorType: STAFF`, `scope: THEJA`, the staff id, name and role, the reason, and `businessId` when the target belongs to a Business. Events without these fields are USER and BUSINESS; the Business console's audit shows only BUSINESS. `GET /admin/v1/audit-events`: OWNER sees every event, SUPPORT and FINANCE their own, VIEWER none.
- **Users:** search (users by email prefix or id, Businesses by name prefix or id, devices by id or install id; 10 each), user list and detail (providers only, never their subject), devices, linked accounts, licenses and the last 90 activity days. Staff see identifiers masked (a phone keeps its country code and last 3 digits, `+91 ••••• ••118`; anything else its first 2 characters, `su•••••`); `POST /admin/v1/linked-accounts/{id}/reveal` (OWNER, SUPPORT, step-up, 20 per hour per staff member) returns it once and is audited with the label, never the identifier. OWNER and SUPPORT disable (all devices signed out; a Business Owner is 409 `/problems/owner-change-not-allowed`), enable, sign out all app devices, remove one device and reset console 2-step sign-in; OWNER deletes a user (step-up; see Account deletion). Staff never see sign-in codes, tokens, chats, passwords or cookies.
- **Staff:** OWNER only: list, invite (allowed domain; invite email), change role or status (disabling ends their sessions), remove (INVITED deleted, ACTIVE disabled and kept for the audit). The last ACTIVE OWNER can't be demoted, disabled or removed (409 `/problems/last-owner`); nobody changes themselves (409 `/problems/self-change-not-allowed`).
- **Businesses:** every role lists Businesses (filters `q` name prefix or id, `plan`, `status`; Owner email, or the pending Owner invite's email masked; seats; non-archived workspaces; linked accounts) and reads one (Owner or pending invite; the plan's limits; policy; status; counts), its members (as the console lists them) and workspaces (linked accounts, masked, only for OWNER and SUPPORT); its audit (Business and Theja events) for every role but VIEWER. OWNER and SUPPORT onboard a Business (the dev onboarding plus `reason`; an email with a Personal account is 409 `/problems/email-is-personal`; the invite link is never returned), edit its profile (audited with before and after), suspend and resume it (the existing refusals apply; devices are not signed out or wiped), transfer its Owner (the console's rules; 409 `/problems/owner-not-joined` while no member is OWNER, since the pending Owner invite could still be used) and resend the Owner invite while the Owner hasn't joined (else 409 `/problems/owner-already-joined`): with `ownerEmail` (checked like onboarding), or when no Owner invite is left (then `ownerEmail` is required), a new invite for that email replaces the pending one; otherwise the pending one gets a new link for 7 more days; audited with the old and new email masked. OWNER and FINANCE change plan and seats (seats at least those in use, else 409 `/problems/not-enough-seats`; members' `planCode` changes in the same transaction, `accessChangedAt` stays). The list filter `deletionRequested=true` shows Businesses whose Owner asked for deletion; list and detail show `deletionRequestedAt` and `deletedAt` (detail also the reason). Staff OWNER deletes one with `DELETE /admin/v1/businesses/{id} {reason, totpCode, confirmName}` (step-up; `confirmName` must be the name, else 400; audited `business.delete`): invites first, then each member (app devices wiped, all devices revoked, then removed as usual), workspace linked accounts tombstoned with their device rows, workspace roles and workspaces; last the Business becomes a DELETED tombstone (name, invoice and tax fields kept; logo and policy cleared). It is not one transaction, but each part can be repeated, so after a failure part-way (the Business is not yet DELETED) calling again finishes the job. A DELETED Business can be read but every admin write is 404; counts, the dashboard and analytics leave it out.
- **Notes:** internal notes on a user or a Business (`notes`; 1 to 2000 characters; newest first). Every role reads; OWNER, SUPPORT and FINANCE add; no edit, delete, reason or audit.
- **Site health:** `site_failures` aggregated live per domain over a window by receipt time (default 7 days, at most 90; optional platform and app version): count, distinct users (never listed), by kind and platform, top 5 app versions, last seen and the domain's site support status, most reported first (200 domains). Per domain also a daily trend (IST days) and the latest 20 reports without user. OWNER and SUPPORT set site support (`site_support`, exactly one of a linked account type or a domain: status SUPPORTED, KNOWN_ISSUES or NOT_SUPPORTED, loginSync ON, BETA or OFF (default), up to 20 unsupported text patterns of 200 characters, a note); the apps read every entry at `GET /v1/site-support` with an ETag (`If-None-Match` gives 304).
- **Dashboard and analytics:** numbers that can be counted again from stored rows (sign-ups, identities, activity, product events, removed devices, deletions, new Businesses, members joined) are aggregated live and reused for 5 minutes in memory per query (`app.analytics.cache-ttl`); totals that are only true on the day (users by status and plan, paying users, active app devices by platform and app version, linked accounts by type, Personal users and workspaces at their limit, Businesses by status, seats bought and used, workspaces) are written once a day to `daily_stats`, split by edition (users without one count as Personal). A job at 02:00 IST writes yesterday, and startup writes it when missing (`app.analytics.nightly-enabled`, default true, false in tests; no backfill, since past totals can't be rebuilt); `_id` is the day, so a second write is skipped (a partial one is replaced). `POST /admin/v1/analytics/snapshot {reason}` (OWNER) writes today's now, `partial: true`, audited. `GET /admin/v1/dashboard` (every role): Personal and Business blocks (users, new today and in 7 days, active today, active app devices, paying users by plan; Businesses by status and seats), the five most failing domains of the last 24 hours and today's device-limit and plan-limit hits; `money` (OWNER, FINANCE) has MRR, failed renewals of the last 30 days and overdue Businesses. `GET /admin/v1/analytics/{tab}` (every role) for overview, growth, engagement, devices, linked-accounts, businesses, revenue, funnel and retention: `from` and `to` are IST days (default the last 30, at most 400), `groupBy` day, week or month, filters `edition`, `plan`, `platform` (a figure that can't use one is listed in `ignoredFilters`); one shape for every tab (`metrics`, `series`). Users disabled per period come from the audit log (`user.disable`, `member.remove`). Billing figures (MRR, revenue, ARPU, churned MRR, renewals, failed renewals, refunds, overdue invoices, conversion by payment source) are in paise (INR) for OWNER and FINANCE and null for other roles: MRR is the ACTIVE Razorpay subscriptions (price x seats, yearly / 12; store and complimentary plans add nothing), overdue means Businesses in GRACE or RESTRICTED, failed renewals are `subscription.pending` events; conversion by payment source stays null. `GET /admin/v1/analytics/export?tab=` (OWNER) gives the tab as CSV (`section,period,key,value`), audited `analytics.export`.

## Data model

The MongoDB collections below hold everything the server knows: users and their sign-in identities, devices, refresh tokens, synced linked accounts, site failure reports, plans, subscriptions, billing events, licenses, daily activity, and short-lived sign-in data (codes, rate limits, pending sign-ins, sign-up tokens). IDs are UUIDv7 strings (time-ordered), times are UTC.

| Collection | Key fields | Indexes and notes |
| --- | --- | --- |
| users | \_id, email, displayName, edition (PERSONAL, BUSINESS), businessId (members), status (ACTIVE, DISABLED, DELETED), planCode, createdAt, deletedAt, consoleTotpSecretEnc, consoleTotpEnabled, consoleTotpLastStep, redactedAt | Unique on email (lower-case) where present |
| businesses | \_id, name, legalName, gstin, country, address, website, industry, teamSize, logoUrl, ownerUserId, planCode, seats, policy, status (ACTIVE, GRACE, RESTRICTED, SUSPENDED, DELETED), suspendedReason, createdAt, updatedAt, deletionRequestedAt, deletionRequestReason, deletedAt | No separate billing contact: every email goes to the Owner |
| business\_members | \_id, businessId, userId, businessRole (OWNER, ADMIN, BILLING or null), usesSeat, status (ACTIVE, SUSPENDED), suspendedReason, invitedBy, joinedAt, accessChangedAt | Unique on businessId + userId and on userId (one Business per user) |
| workspaces | \_id, businessId, name, notes, color, allowedTypes, createdBy, createdAt, updatedAt, archivedAt | Index on businessId |
| workspace\_members | \_id, workspaceId, businessId, userId, role (MANAGER, MEMBER), addedBy, addedAt | Unique on workspaceId + userId; index on userId |
| business\_invites | \_id, businessId, emailHash, emailEnc, businessRole, usesSeat, invitedBy, tokenHash, createdAt, expiresAt, usedAt, workspaceRoles, inviteeName (Owner invites, until used) | Unique on businessId + emailHash and on tokenHash; TTL 30 days after expiresAt |
| identities | \_id, userId, provider (email, google, apple), providerSubject | Unique on provider + providerSubject |
| devices | \_id, userId, installId, platform, model, appVersion, osVersion, lastSeenAt, revokedAt, wipeRequestedAt, wipeDeliveredAt | Counts toward max\_devices when not revoked |
| linked\_account\_devices | \_id, linkedAccountId, workspaceId, businessId, userId, deviceId, since | Unique on linkedAccountId + deviceId; index on deviceId |
| audit\_events | \_id, businessId, actorUserId, actorName, actorRole, action, targetType, targetId, targetLabel, workspaceId, details, reason, deviceLabel, ip, createdAt, actorType (USER, STAFF), scope (BUSINESS, THEJA) | Index on businessId + createdAt and businessId + actorUserId + createdAt; append-only, no TTL; missing actorType and scope mean USER and BUSINESS |
| staff | \_id, email, name, role (OWNER, SUPPORT, FINANCE, VIEWER), status (INVITED, ACTIVE, DISABLED), totpSecretEnc, totpLastStep, totpEnrolledAt, invitedBy, createdAt, lastActiveAt | Unique on email; Theja Admin staff, never users |
| staff\_sessions | \_id, staffId, refreshTokenHash, createdAt, lastUsedAt, expiresAt (8 hours), ip, revokedAt | Unique on refreshTokenHash; index on staffId; TTL on expiresAt |
| staff\_pending\_sign\_ins | \_id (pendingToken hash, or `enrol:<staffId>`), staffId, attempts, secretEnc (new authenticator), expiresAt (5 minutes) | TTL on expiresAt |
| notes | \_id, targetType (USER, BUSINESS), targetId, staffId, staffName, text, createdAt | Index on targetType + targetId + createdAt; Theja Admin only, never edited or deleted |
| site\_support | \_id, type or domain (exactly one), status (SUPPORTED, KNOWN\_ISSUES, NOT\_SUPPORTED), loginSync (ON, BETA, OFF), unsupportedTextPatterns, note, updatedBy, updatedAt | Unique sparse on type and on domain |
| refresh\_tokens | \_id, deviceId, familyId, tokenHash, expiresAt, usedAt, revokedAt | TTL index on expiresAt |
| linked\_accounts | \_id (the app's UUID; server-made for workspaces), userId (Personal), businessId, workspaceId, addedBy (workspaces), label, type, identifierEnc, identifierHash (workspaces), domain, color, order, version, createdAt, updatedAt, deletedAt | Index on userId + updatedAt and on workspaceId + updatedAt for `since` queries; TTL 90 days on deletedAt (tombstones only) |
| site\_failures | \_id, userId, deviceId, type, domain, kind, errorCode, platform, osVersion, appVersion, engineVersion, occurredAt, receivedAt | Index on domain + receivedAt; TTL 180 days on receivedAt |
| plans | \_id (plan code), edition, name, limits, paid, revenuecatEntitlement, active, updatedAt, updatedBy | Seeded from `app.plans` (never overwritten); edited by staff without an app release |
| plan\_prices | \_id, planCode, region, period (MONTHLY, YEARLY), currency, amount (minor units, per seat for Business), razorpayPlanId, active, createdAt | Newest active per plan + region + period wins, region US is the fallback; unique razorpayPlanId |
| subscriptions | \_id, ownerType (USER, BUSINESS), ownerId, source (RAZORPAY, REVENUECAT), externalId, planCode, razorpayPlanId, period, region, seats, status (CREATED, ACTIVE, PENDING, HALTED, CANCELLED, COMPLETED), currentPeriodEnd, cancelAtPeriodEnd, planEndedAt, cancelRetryAt, createdAt, updatedAt, shortUrl | One per purchase chain; index on ownerType + ownerId, unique externalId |
| payments | \_id, subscriptionId, ownerType, ownerId, razorpayPaymentId, razorpayInvoiceId, amount, currency, status, paidAt, invoiceUrl | Unique razorpayPaymentId |
| refunds | \_id, paymentId, razorpayRefundId, amount, currency, status (PENDING, PROCESSED, FAILED), reason, staffId, createdAt, processedAt, planEnded | Unique razorpayRefundId; index on paymentId |
| auto\_refunds | \_id (userId), planCode, paidOn, requestedAt, lockedUntil, completedAt, refundIds | A user's one automatic refund; the \_id makes a second impossible |
| billing\_events | \_id (provider event ID), source, type, payload, receivedAt, processedAt, redactedAt | Unique \_id makes webhooks idempotent |
| licenses | \_id (jti), userId, deviceId, planCode, issuedAt, expiresAt, revokedAt | Audit and revocation |
| otp\_codes, rate\_limits, pending\_sign\_ins, sign\_up\_tokens, account\_deletion\_tokens | key, hash or count, expiresAt | TTL index, replaces Redis |
| user\_activity\_days | \_id, userId, day (yyyy-MM-dd, IST, Asia/Kolkata), platform, appVersion, firstSeenAt, edition, businessId (none on older rows: Personal) | One row per user per day, inserted on sign-in and refresh, never updated; unique on userId + day, TTL 400 days; for later analytics, no endpoints |
| daily\_stats | \_id (yyyy-MM-dd, IST), createdAt, partial, personal and business (users, by status, by plan, paying by plan, devices, by platform, by app version top 10 + other, linked accounts, by type), personalUsersAtLimit, businesses (by status, seats bought, seats used, workspaces, workspaces at limit) | One per day, written once by the nightly job; never edited or backfilled |
| product\_events | \_id, userId, type (UPGRADE\_VIEWED, DEVICE\_LIMIT\_HIT, PLAN\_LIMIT\_HIT), source, platform, edition, day (yyyy-MM-dd, IST), createdAt | Unique on userId + type + day; index on type + day; TTL 400 days on createdAt |
| console\_totp\_pending | \_id (pendingToken hash), userId, device, inviteToken, attempts, expiresAt (5 minutes) | TTL on expiresAt |

## API endpoints

All routes are versioned under `/v1` (Theja Admin under `/admin/v1`), JSON over HTTPS, errors as RFC 9457 problem details. Each error case is one `ErrorCode` (status, type, title, default detail) thrown as an `ApiException` and rendered by one global handler; validation errors are 400 with an `errors` list of fields, unexpected errors 500 without internal messages. Which paths are public, authenticated or docs-only is configuration (`app.security`); browser origins are `app.cors`.

| Method and path | Auth | Purpose |
| --- | --- | --- |
| POST /v1/auth/email/start | none, rate-limited | Send a 6-digit code for `SIGN_IN` (account must exist) or `SIGN_UP` (must not) |
| POST /v1/auth/email/verify | none, rate-limited | Code + device info → tokens |
| POST /v1/auth/oauth/google, /apple | none, rate-limited | Provider ID token + device info + intent → tokens |
| POST /v1/auth/oauth/sign-up | none, rate-limited | `signUpToken` from a social `SIGN_IN` 404 + device info → creates the account, tokens |
| POST /v1/auth/refresh | refresh token | Rotate tokens (403 `/problems/device-wiped` after a remote wipe) |
| POST /v1/auth/logout | access token | Revoke this device's tokens |
| GET /v1/me | access token | Profile (name, edition), plan, entitlements, `business {id, name, role, status}` for members |
| PATCH /v1/me | access token | Change `displayName` |
| POST /v1/me/deletion/start, /confirm | access token | Email a deletion code; with it, delete the account (Business Owner 409) |
| POST /v1/account-deletion/start, /verify, /confirm | none, rate-limited | Delete an account from the website: email a code; code → summary and `deletionToken`; token → deleted |
| POST /v1/web/subscription/start, /verify | none, rate-limited | Sign in to the website's Manage subscription page: email a code; code → 30-minute session |
| POST /v1/web/subscription/handoff | access token | A single-use code (2 minutes) to open that page from the app |
| POST /v1/web/subscription/handoff/verify | none, rate-limited | That code → the same 30-minute session |
| GET /v1/web/subscription, POST /logout | website session | The plan to show; sign out |
| GET /v1/web/subscription/quote, POST /change | website session | What a plan costs now; the Razorpay Checkout to buy it or approve the change |
| POST /v1/web/subscription/payment | website session | Confirm what Checkout gave back; the plan to show |
| POST /v1/web/subscription/cancel | website session | Cancel: within 7 days of the first payment a refund of the current plan's payment (once per user), else at the end of the paid period |
| POST /v1/me/console-2fa/setup, /enable, /disable | access token (console session) | Console 2-step sign-in |
| POST /v1/auth/console/totp | none, rate-limited | `pendingToken` + authenticator code → tokens (console with 2-step on) |
| POST /v1/events/upgrade-viewed | access token | Upgrade offer shown (once per user per day) |
| GET /v1/devices | access token | List devices |
| DELETE /v1/devices/{id} | access token | Remove a device, free a slot |
| GET /v1/linked-accounts?since= | access token | Live linked-account list, or changes (with tombstones) since a time |
| PUT, DELETE /v1/linked-accounts/{id}/device | access token (Business members, Dual App) | This device uses (or no longer uses) a workspace linked account |
| PUT /v1/linked-accounts/{id} | access token | Add (checks max-linked-accounts) or update one linked account |
| DELETE /v1/linked-accounts/{id} | access token | Remove one linked account (soft delete) |
| PUT /v1/linked-accounts/order | access token | Save the list order |
| DELETE /v1/linked-accounts | access token | Delete the server copy (sync turned off) |
| POST /v1/reports/site-failures | access token, 100/h per device | Report websites that fail to load in Dual App (1 to 50 per call) |
| GET /v1/site-support | access token | Site support entries (types and domains), ETag and 304 |
| POST /v1/licenses | access token, 60/h per device | Issue (or renew) the license for this device |
| POST /v1/billing/revenuecat/sync | access token, 20/h per user | Ask the server to re-check RevenueCat after a purchase or restore (Personal only) |
| POST /v1/billing/razorpay/subscriptions | access token | Create a Razorpay subscription for desktop/web checkout |
| POST /v1/webhooks/revenuecat | authorization header (shared value) | Purchases, renewals, cancellations, refunds from both stores |
| POST /v1/webhooks/razorpay | X-Razorpay-Signature (HMAC SHA256) | Web subscription events |
| GET /.well-known/jwks.json | none | Public keys for license and access tokens (`Cache-Control: public, max-age=3600`) |
| GET /actuator/health | internal only | Health checks |
| GET /v1/business/invites/{token} | none | Invite preview for the join screens (VALID, EXPIRED, USED) |
| POST /v1/business/invites | access token (Owner, Admin) | Invite 1 to 50 emails (seat check, per-email results, resend) |
| POST /v1/business/invites/{id}/resend | access token (Owner, Admin) | New link for a pending invite, same roles |
| DELETE /v1/business/invites/{id} | access token (Owner, Admin) | Revoke a pending invite |
| GET, PATCH /v1/business | access token (any member; PATCH Owner) | Business profile, plan, limits, seats, status, my role |
| POST /v1/business/deletion-request/code | access token (Owner) | Email the code the deletion request needs |
| POST /v1/business/deletion-request | access token (Owner), reason, code | Ask Theja to delete the Business (once) |
| DELETE /v1/business/deletion-request | access token (Owner) | Cancel the pending request |
| GET /v1/business/members | access token (Owner, Admin; Billing names and roles only) | Members and pending invites |
| PATCH /v1/business/members/{userId} | access token (Owner, Admin) | Change a member's Business role |
| POST /v1/business/members/{userId}/suspend, /resume | access token (Owner, Admin) | Suspend (signs out, keeps the seat) or resume a member |
| POST /v1/business/members/{userId}/remove | access token (Owner, Admin) | Remove a member (disabled, seat freed); optional `reason` in the body |
| POST /v1/business/transfer-owner | access token (Owner) | Make an active Admin or Billing member the Owner |
| GET, PUT /v1/business/policy | access token (Owner, Admin) | Lock required, allowed types, devices per member |
| GET /v1/business/members/{userId} | access token (Owner, Admin) | Member detail with app devices and device limit |
| POST /v1/business/members/{userId}/devices/{deviceId}/sign-out, /sign-out-all, /wipe | access token (Owner, Admin) | Sign out one or all app devices; remote wipe |
| GET /v1/business/audit, /audit/export | access token (Owner, Admin) | Audit log (filters, paging) and CSV export |
| GET /v1/business/stats | access token (Owner, Admin) | Dashboard numbers |
| POST /dev/businesses | none; only with `app.dev-tools.enabled` (never under prod) | Temporary Business onboarding until Theja Admin |
| GET, POST /v1/business/workspaces | access token (list: Owner, Admin, MANAGER; create: Owner, Admin) | Workspaces with usage; create within the limit |
| GET, PATCH /v1/business/workspaces/{id} | access token (Owner, Admin, its MANAGERs) | A workspace; change name, notes, color, allowed types |
| POST /v1/business/workspaces/{id}/archive, /restore | access token (Owner, Admin) | Archive; restore within 30 days and the limit |
| GET /v1/business/workspaces/{id}/members | access token (Owner, Admin, its MANAGERs) | Workspace roles, plus Owners and Admins through their Business role |
| PUT, DELETE /v1/business/workspaces/{id}/members/{userId} | access token (Owner, Admin, its MANAGERs) | Give, change or remove a workspace role |
| PUT /v1/business/members/{userId}/workspace-roles | access token (Owner, Admin) | Set all of a member's workspace roles in one transaction |
| GET /v1/business/linked-accounts | access token (Owner, Admin, MANAGER) | Workspace linked accounts (identifiers decrypted), filtered by workspace, type, added by |
| POST /v1/business/workspaces/{id}/linked-accounts | access token (Owner, Admin, its MANAGERs) | Add a linked account (allowed type, limit, no duplicate identifier) |
| PATCH, DELETE /v1/business/linked-accounts/{id} | access token (Owner, Admin, the workspace's MANAGERs) | Change label, color, identifier; soft delete |
| POST /admin/v1/auth/email/start, /email/verify, /totp, /skip-totp | none, rate-limited | Staff sign-in: email code (allowed domain), then TOTP, or without an authenticator enrol or skip → admin tokens |
| POST /admin/v1/auth/step-up/email | admin token (all roles), 5/h | Email a step-up code |
| GET /admin/v1/me/security; POST /admin/v1/me/totp/start, /confirm; DELETE /admin/v1/me/totp | admin token (all roles); step-up to start or remove | Own authenticator and sessions |
| POST /admin/v1/auth/refresh, /logout | admin refresh cookie, allowed `Origin`, `X-Theja-Admin: 1` | Rotate the refresh cookie and get a new access token; end the session and clear the cookie |
| GET /admin/v1/search?q= | admin token (all roles) | Users, Businesses, devices (10 each) |
| GET /admin/v1/users, /users/{id}, /users/{id}/devices, /licenses, /activity | admin token (all roles) | User list and filters, detail, devices, licenses, last 90 activity days |
| GET /admin/v1/users/{id}/linked-accounts | admin token (OWNER, SUPPORT) | Linked accounts with masked identifiers |
| POST /admin/v1/linked-accounts/{id}/reveal | admin token (OWNER, SUPPORT), step-up | Full identifier once, audited |
| POST /admin/v1/users/{id}/disable, /enable, /sign-out-all; DELETE /admin/v1/users/{id}/devices/{deviceId} | admin token (OWNER, SUPPORT), reason | Disable (signs out everywhere), enable, sign out app devices, remove a device |
| POST /admin/v1/users/{id}/console-2fa/reset | admin token (OWNER, SUPPORT), reason | Turn off a user's console 2-step sign-in |
| DELETE /admin/v1/users/{id} | admin token (OWNER), reason, step-up | Delete a user (Business Owner 409) |
| GET /admin/v1/audit-events | admin token (OWNER all; SUPPORT, FINANCE own) | Audit events with filters and paging |
| GET, POST /admin/v1/staff; PATCH, DELETE /admin/v1/staff/{id} | admin token (OWNER), reason; step-up to change or remove | Staff list, invite, role or status change, removal |
| POST /admin/v1/staff/{id}/totp/reset | admin token (OWNER), reason, step-up | Clear a member's authenticator and end their sessions |
| GET /admin/v1/subscriptions, /payments, /payments/{id}/refunds, /billing-events | admin token (all roles; raw event payload OWNER, FINANCE) | Subscriptions, payments, refunds and webhook events |
| GET /admin/v1/payments.csv | admin token (OWNER, FINANCE) | Payments as CSV, audited |
| POST /admin/v1/payments/{id}/refund | admin token (OWNER, FINANCE), reason, step-up | Refund a Razorpay payment, fully or partly; a full refund of the charge that pays for the current period cancels the subscription at once and ends its plan (`planEnded`, `razorpayCancelPending`), any other refund leaves it |
| POST /admin/v1/billing-events/{id}/retry | admin token (OWNER, FINANCE), reason | Process a failed webhook event again |
| GET /admin/v1/businesses, /businesses/{id}, /members, /workspaces | admin token (all roles; workspace accounts OWNER, SUPPORT) | Business list and filters, detail, members, workspaces |
| GET /admin/v1/businesses/{id}/audit | admin token (OWNER, SUPPORT, FINANCE) | Business and Theja audit events of the Business |
| POST /admin/v1/businesses; PATCH /admin/v1/businesses/{id}; POST .../suspend, /resume, /transfer-owner, /resend-owner-invite | admin token (OWNER, SUPPORT), reason | Onboard (no invite link returned), edit profile, suspend, resume, transfer Owner, resend Owner invite |
| PUT /admin/v1/businesses/{id}/plan | admin token (OWNER, FINANCE), reason | Plan and seats (members follow) |
| DELETE /admin/v1/businesses/{id} | admin token (OWNER), reason, step-up, confirmName | Delete a Business, keeping a DELETED tombstone; safe to repeat |
| GET, POST /admin/v1/users/{id}/notes, /admin/v1/businesses/{id}/notes | admin token (all read; OWNER, SUPPORT, FINANCE add) | Internal notes |
| GET /admin/v1/site-health, /site-health/{domain} | admin token (all roles) | Site failures per domain; one domain's trend and latest reports |
| GET /admin/v1/dashboard | admin token (all roles) | Personal and Business at a glance, latest problems, money |
| GET /admin/v1/analytics/{tab} | admin token (all roles) | Analytics tab (live and snapshot numbers; billing figures for OWNER, FINANCE) |
| GET /admin/v1/analytics/export?tab= | admin token (OWNER) | The tab as CSV, audited |
| POST /admin/v1/analytics/snapshot | admin token (OWNER), reason | Write today's partial snapshot now, audited |
| PUT /admin/v1/site-support | admin token (OWNER, SUPPORT), reason | Set support for a type or domain |

## Payments

RevenueCat handles Google Play and App Store purchases; Razorpay handles desktop and web. Our server never talks to Google or Apple billing directly and treats RevenueCat and Razorpay as the source of truth.

**Mobile (RevenueCat)**

1. After sign-in the app calls RevenueCat `logIn(userId)` so the RevenueCat customer ID equals our user ID.
2. The app shows Plus and Pro from RevenueCat Offerings; the stores show local prices (₹50 and ₹149 in India).
3. The user buys; RevenueCat validates the receipt with the store.
4. The app calls `POST /v1/billing/revenuecat/sync`; the server lists the customer's subscriptions from RevenueCat API v2 (`GET /v2/projects/{project_id}/customers/{userId}/subscriptions`, Bearer secret key), maps the entitlements of those that give access to a plan (highest tier wins), saves one REVENUECAT subscription per user and answers with it; the app then refreshes its license. Unlock is instant.
5. RevenueCat webhooks (purchase, renewal, product change, cancellation and refund, billing issue, expiration, transfer) reach `/v1/webhooks/revenuecat`. The server checks the `Authorization` header against the configured value (constant time), stores the event by its ID (duplicates are ignored), skips TEST and, unless allowed, SANDBOX events, then re-reads each named user (`app_user_id`, and both sides of a TRANSFER) from RevenueCat, as RevenueCat recommends; the event body never decides the plan. A RevenueCat outage never downgrades anyone: the webhook keeps the error, the sync answers 502, and the hourly job refreshes subscriptions past their period end.

**One paid source per user.** A Personal user's plan is the higher of an ACTIVE or PENDING Razorpay subscription and an ACTIVE or BILLING_ISSUE RevenueCat one, else free. A web checkout is refused (409 `/problems/store-subscription-active`) while a store subscription is active. Store subscriptions can't be cancelled by the server: deleting the account goes ahead and tells the user to cancel in the App Store or Google Play.

**Desktop and web (Razorpay)**

1. The desktop app opens a checkout page on our website in the browser.
2. The server creates a Razorpay subscription for the plan and returns its ID; Razorpay Checkout takes payment (UPI AutoPay, cards). A Business buys the same way from the console, with one Razorpay subscription whose quantity = seats (the per-seat price × seats).
3. Razorpay webhooks (`subscription.activated`, `subscription.charged`, `subscription.pending`, `subscription.halted`, `subscription.cancelled`, `subscription.completed`, `subscription.updated`, `payment.failed`) reach `/v1/webhooks/razorpay`; the server verifies `X-Razorpay-Signature` (HMAC SHA256 of the raw body with the webhook secret) and updates the subscription.
4. The desktop app refreshes its license and unlocks.

**Rules to respect:** the phone apps must not show or link to the Razorpay price; a plan bought on desktop can still unlock the phone apps when the user signs in, which store rules allow for multiplatform services. Lifetime is added later as a non-renewing product in RevenueCat and a one-time Razorpay order.

Sources: [RevenueCat webhooks](https://www.revenuecat.com/docs/integrations/webhooks).

## Security

**Client IP.** With `app.trust-proxy=true` the client IP (rate limits, audit, staff sessions) is the `X-Forwarded-For` entry our own proxy added: `app.trusted-proxy-hops` (default 1, `APP_TRUSTED_PROXY_HOPS`) entries from the right. Earlier entries are written by the caller and ignored; with fewer entries, or without trust-proxy, the socket address is used.

A cloud KMS is not required. What matters is that the private signing key is never in the repository or Docker image, only the server can read it, and it can be rotated.

| Where the signing key lives | Cost and effort | Risk | Fit |
| --- | --- | --- | --- |
| Docker secret or env var, set from GitHub Actions secrets | Free, simplest | Anyone with shell access to the server can copy it | Fine for launch |
| Secret manager (AWS Secrets Manager, Google Secret Manager, Doppler, Infisical) | Low monthly cost | Access is logged and can be revoked | Recommended |
| Cloud KMS or HSM | Every signature is a network call | Key can never be copied | Later, if revenue justifies it |

Recommendation: load the ES256 key from a secret manager at startup and keep a `kid` on every token, so moving to KMS later is a configuration change, not a redesign. If a key leaks, mark its `kid` revoked in JWKS, sign with a new key, and apps drop the old key on their next online refresh.

A licensing check that runs on the user's device can always be cracked by a determined person; the aim is to make it not worth the effort while honest users see no friction.

- **Binding:** licenses carry the device ID, so copying a token to another device fails.
- **Server-side limits:** account counts and device counts are enforced on the server, not only in the app.
- **Genuine app:** Play Integrity and App Attest at sign-in and activation (see How the apps trust tokens and users).
- **Abuse limits:** TTL-based counters on code sends, sign-in attempts and activations per user and IP.
- **Data protection:** phone numbers and usernames in the linked-account list are encrypted (AES-256-GCM) before storage; the data key (`APP_DATA_KEY`) comes from the same secret manager.
- **Privacy law:** account deletion removes all personal data within 30 days (store policy and India's DPDP Act).
- **Transport:** HTTPS only, HSTS, certificate pinning in the apps for the API host.

## Project structure, phases and open questions

Start as one deployable service (a modular monolith) with a package per area; split later only if one area needs to scale on its own.

```
dual-license-server/
  pom.xml
  Dockerfile
  .github/workflows/ci.yml        build, test, push image, deploy
  src/main/java/app/dual/dual_license_server/
    auth/        email codes, Google/Apple sign-in, tokens
    device/      device registration and limits
    linkedaccount/  synced linked-account list (identifiers encrypted by common/security/DataCipher)
    report/      site failure reports from the apps
    business/    Business edition: businesses, members, invites, joining, console checks, workspaces
    license/     plans, entitlements, token signing, JWKS
    billing/     RevenueCat and Razorpay clients and webhooks
    user/        profile, deletion
    notification/  emails sent from application events (after commit)
    common/      errors (ErrorCode, ApiException, handler), security and CORS config, key loading, rate limits
  Each area: controller (path, validation, docs, one service call) -> service -> repository;
  dto/request, dto/response records and a MapStruct mapper per area.
  src/test/java/...               Testcontainers (MongoDB) tests
  CLAUDE.md                       rules for Claude Code
  docs/design.md                  this document
```

**Phases**

1. **Skeleton:** Maven project on Boot 4.2, MongoDB, Docker image, GitHub Actions CI, health checks.
2. **Auth and devices:** email code, Google and Apple sign-in, refresh rotation, device list.
3. **Licenses:** plan limits, token signing, `POST /v1/licenses`, JWKS; license check in the apps.
4. **Linked accounts:** linked-accounts API with plan limits and encryption; sync in the apps.
5. **Billing:** RevenueCat sync and webhooks, then Razorpay checkout and webhooks.
6. **Launch:** account deletion, monitoring, load test, website copy update.

**Open questions for you**

- [ ] Plus and Pro billing period: monthly, yearly, or both (₹50 and ₹149 assumed monthly)
- [x] Does Free or Plus include the desktop app? Yes: desktop is included in every plan.
- [x] Device limit per plan: Free 1, Plus and Pro unlimited (`max-devices: -1`)
- [ ] Existing users after the update: sign in at the next launch, or allow a few days' grace first?
- [ ] Hosting for the server and MongoDB (MongoDB Atlas in Mumbai region, or a VPS)
- [ ] Email sender for sign-in codes (Amazon SES, Resend, Postmark)
- [ ] Repository name and GitHub account for the server code

## Continuing this work in Claude Code

The context lives in three places that outlast this conversation: this document, the Dual App project's memory, and (once it exists) the code repository. Any new Claude Code session that can read those starts where this one stopped.

**Easiest: keep building inside this project.**

1. Create an empty private GitHub repository for the server (or ask here and Claude creates it).
2. Connect GitHub and add the repository to the project under Project settings, Resources.
3. In the project chat, say "start building the licensing server from the design doc, phase 1". The new thread reads this doc and the project memory, so nothing needs repeating.

**In your own terminal or IDE.**

1. Put this design into the repository as `docs/design.md` and add a short `CLAUDE.md` that points to it and lists the rules (Boot 4.2, WebFlux only, no blocking calls, reactive MongoDB, Maven). Claude Code reads `CLAUDE.md` automatically in every session: terminal, VS Code, JetBrains or web.
2. To pull a cloud coding session into your terminal, run `claude --teleport` from a checkout of the same repository (clean git state, branch pushed, signed in with your claude.ai account). Inside a session, `/teleport` does the same.
3. `claude --continue` reopens your last local session and `claude --resume` lets you pick one; these only see sessions started on that machine.

This design conversation has no repository attached, so it cannot be teleported itself; the doc and `CLAUDE.md` are what carry it over. Source: [Claude Code in the cloud](https://code.claude.com/docs/en/claude-code-on-the-web).
