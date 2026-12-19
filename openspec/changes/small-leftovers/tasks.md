# Tasks

## 1. Staff invite email template

- [x] 1.1 Add `src/main/resources/templates/staff-invite.html`, copying `member-invite.html`'s head, table layout, header band, button and footer and changing only the words. Placeholders: `${name}`, `${email}`, `${roleName}`, `${inviterName}`, `${signInUrl}`, plus the shared `${logoUrl}`, `${supportUrl}`, `${privacyUrl}`, `${termsUrl}`, `${year}`.
- [x] 1.2 `StaffInvitedEvent` gains `role` and `inviterName`. `AdminStaffService.invite` fills them from the invited role and the caller's name. `EmailNotificationListener`, `EmailSender`, `LoggingEmailSender` and `SmtpEmailSender.sendStaffInvite` take them, and `sendStaffInvite` renders the template instead of the inline HTML, with `signInUrl = <site-url>/admin`.
- [x] 1.3 Test in `SmtpEmailSenderTests`: the staff invite is rendered with the role in words, the inviter's name and the sign-in link, and has no `${` left. Run `SmtpEmailSenderTests`, `AdminStaffTests` and `EmailNotificationListenerTests`.

## 2. Invite links by Business role

- [x] 2.1 `member-invite.html`: replace only the button link and text and the first two steps' words with `${actionUrl}`, `${actionText}`, `${stepOneTitle}`, `${stepOneText}`, `${stepTwoText}`. Nothing else in the file changes.
- [x] 2.2 `SmtpEmailSender.sendBusinessInvite`: for OWNER, ADMIN and BILLING, pass `<console-url>/invite/<token>` and the console wording. For anything else, pass `<download-url>?invite=<token>` and today's app wording, word for word.
- [x] 2.3 Tests, one per case: ADMIN and BILLING invites link to the console, the onboarded OWNER links to the console, and plain member and MANAGER-only invites link to the download page. Run `SmtpEmailSenderTests` and the invite tests (`BusinessInviteTests`).

## 3. Business fields, errors and refusal

- [x] 3.1 `Business` gains `deletionRequestedAt`, `deletionRequestReason`, `deletedAt` and `Status.DELETED`. `ErrorCode` gains `DELETION_ALREADY_REQUESTED` (409 `/problems/deletion-already-requested`) and `BUSINESS_DELETED` (403 `/problems/business-deleted`).
- [x] 3.2 `MembershipService.refusal` and `prepareJoin` refuse DELETED with `BUSINESS_DELETED`, checked before SUSPENDED. Test: a membership inserted into a DELETED Business gets 403 `/problems/business-deleted` on `GET /v1/business` and on console sign-in.

## 4. Owner deletion request

- [x] 4.1 `MailProperties.supportEmail` with `app.mail.support-email: ""` in `application.yaml` (env `APP_MAIL_SUPPORT_EMAIL`). New template `business-deletion-request.html` (Business name, id and reason). `EmailSender.sendDeletionRequest` in the SMTP and logging senders.
- [x] 4.2 `BusinessService.requestDeletion(userId, reason)`, Owner only. One conditional update sets `deletionRequestedAt` and `deletionRequestReason`; if nothing was updated, the answer is 409. Then it audits `business.deletion-request` and publishes `BusinessDeletionRequestedEvent`, whose `toString` shows only the id. The listener sends to support and skips when `supportEmail` is blank.
- [x] 4.3 `POST /v1/business/deletion-request {reason}` (5 to 500) in `BusinessController` with OpenAPI annotations, answering 204. `BusinessResponse.deletionRequestedAt`.
- [x] 4.4 Tests:
  - Owner gets 204 and `GET /v1/business` shows the field.
  - Admin and Billing get 403.
  - A second request gets 409.
  - The audit event is present.
  - The support email is sent when `app.mail.support-email` is set, and skipped (still 204) when it is empty.
  - Run the Business tests.

## 5. Theja Admin: requests and delete

- [x] 5.1 Admin list row and detail add `deletionRequestedAt` and `deletedAt`, and the list takes the filter `deletionRequested=true`. Test: the filter returns only requested Businesses, each with the field.
- [x] 5.2 `BusinessService.deleteBusiness(business)`, safe to run again after a failure part-way:
  - invites deleted by `businessId` first, so no one joins meanwhile;
  - each member's app devices wiped and all devices revoked, then `removeMember` (a failure leaves the membership, so a retry finds it);
  - workspace linked accounts tombstoned, their `linked_account_devices` deleted;
  - `workspace_members` and `workspaces` deleted by `businessId`;
  - the tombstone saved last (status DELETED, `deletedAt`, and `contactPhoneEnc`, `logoUrl`, `policy` cleared).
- [x] 5.3 `AdminBusinessService.delete` (staff OWNER, step-up, `confirmName` equal to the name or 400, 404 when missing or already DELETED) and staff audit `business.delete`. `DELETE /admin/v1/businesses/{id}` with an `AdminDeleteBusinessRequest {reason, totpCode, confirmName}` and OpenAPI annotations. Admin writes on a DELETED Business are 404 (`liveBusiness`); reads still work.
- [x] 5.4 Tests (`AdminBusinessDeleteTests`):
  - SUPPORT gets 403, a wrong TOTP is refused, a wrong `confirmName` gets 400.
  - On success: members removed and their devices wiped, former members refused at sign-in like removed members, invites and workspaces gone, linked accounts tombstoned.
  - Tombstone fields kept and cleared.
  - Detail and audit still readable; a plan change on it gets 404.
  - A delete whose device wipe fails once is 5xx and leaves the Business not DELETED; run again, it is 204 and ends in the same state as a clean delete, with one `business.delete` audit.
  - Run `AdminBusinessTests`.

## 6. Counts

- [x] 6.1 `DailyStatsService.businesses` leaves out DELETED Businesses, and `AdminAnalyticsService`'s per-day Businesses criteria adds `status ne DELETED`. Test: after a delete, the Businesses tab and the dashboard don't count it. Run `AdminAnalyticsTests`, `AdminDashboardTests` and `DailyStatsTests`.

## 7. Docs and full run

- [x] 7.1 `CLAUDE.md` and `docs/design.md`: only the parts this change adds (staff invite template, invite links by role, Business deletion), plus a row for `APP_MAIL_SUPPORT_EMAIL` in the config table. Run `OpenApiDocTests`; when it regenerates `docs/openapi.yaml`, check the diff covers only the new endpoints and fields, then rerun it to pass.
- [x] 7.2 Run the full suite with `./mvnw verify -Dapp.dev-tools.enabled=false` and report the counts. Do not commit or push.
