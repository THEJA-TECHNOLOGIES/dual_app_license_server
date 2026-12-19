## Context

Everything this change needs already exists:
- `SmtpEmailSender.render` and its templates, which fail on a missing `${key}`.
- `BusinessService.removeMember(member)`: membership and workspace roles deleted, user DISABLED without a Business, app devices wiped, all devices revoked; its own transaction.
- `StaffAccess.caller(..., OWNER)` and `stepUp(caller, code)`, used the same way by `DELETE /admin/v1/users/{id}`.
- `AuditService.record` and the staff audit helper in `AdminBusinessService`.
- `MembershipService.refusal(business, member)` and `prepareJoin`, which refuse SUSPENDED Businesses.
- `DailyStatsService.businesses` and `AdminAnalyticsService`'s `perDay("businesses", ...)`, which count Businesses.

What happens today:
- `sendStaffInvite` builds inline HTML.
- `sendBusinessInvite` always links to `downloadUrl?invite=<token>`, and `member-invite.html` says "Install Dual App" / "Get Dual App".

## Goals / Non-Goals

**Goals**
- The staff invite email uses a template.
- Console roles get console links.
- Owner deletion request; Theja Admin's view of requests and its step-up delete; a DELETED tombstone that is refused and left out of counts.

**Non-Goals**
- Console refresh cookie and `X-Dual-Console`.
- View as Business.
- Restoring a deleted Business.
- Purging the tombstone.
- Changing the email rules for onboarding.

## Decisions

1. **Staff invite.**
   - `StaffInvitedEvent` gains `role` (`StaffRole`) and `inviterName`, filled in `AdminStaffService.invite` from the caller's name.
   - `EmailSender.sendStaffInvite(email, name, role, inviterName, signInUrl)` renders `staff-invite.html`, a copy of `member-invite.html`'s head, layout, header band, button and footer with new words.
   - The role in words comes from a small switch: Owner, Support, Finance, Viewer.
   - `LoggingEmailSender` gets the same signature.

2. **Invite links.**
   - `SmtpEmailSender.sendBusinessInvite` already gets the `BusinessRole`. For OWNER, ADMIN or BILLING it passes `actionUrl = consoleUrl + "/invite/" + token` and console wording. Otherwise it passes `actionUrl = downloadUrl + "?invite=" + token` and today's app wording.
   - `member-invite.html` replaces only the button link and text and the first two steps' words with placeholders: `${actionUrl}`, `${actionText}`, `${stepOneTitle}`, `${stepOneText}`, `${stepTwoText}`. The rest is unchanged.
   - Console wording:
     - Button: "Open the invite".
     - Step one: "Open the invite" / "In the Dual App Business console."
     - Step two: "Sign in with this email, ${email}."
   - App wording is today's text exactly.
   - The workspace grants don't matter; only the Business role decides.
   - *Alternative:* a second template for console invites. Rejected: it would duplicate a whole file for five strings.

3. **Business fields.** `Business` gains `deletionRequestedAt`, `deletionRequestReason` and `deletedAt` (all nullable, so existing documents read as before), and `Status.DELETED`.
   - `BusinessResponse` adds `deletionRequestedAt`; Theja Admin's list row and detail add `deletionRequestedAt` and `deletedAt`. MapStruct maps them by name.
   - No index is needed: the filter runs on the staff list, which is small, like the existing `status` and `plan` filters.

4. **Deletion request.**
   - `BusinessService.requestDeletion(userId, reason)` checks the caller is Owner, then sets the two fields with one conditional update (`deletionRequestedAt` null and status not DELETED). If nothing was updated, the answer is 409 `DELETION_ALREADY_REQUESTED`. This makes two requests at once safe.
   - Then it audits `business.deletion-request` and publishes `BusinessDeletionRequestedEvent(businessId, businessName, reason)`.
   - The notification listener sends it to support. The event is published after the write, like the other Business events.
   - `MailProperties` gains `supportEmail` (`app.mail.support-email: ""` in `application.yaml`). The listener skips the send when it's blank.
   - New template `business-deletion-request.html`, a copy of the shared layout with the Business name, id and reason.
   - The event's `toString` shows only the Business id: the reason is free text from the customer.

5. **Delete flow** (`AdminBusinessService.delete` → `BusinessService.deleteBusiness(business)`):
   1. The caller must be staff OWNER, then pass step-up. Then the Business is loaded: 404 if missing or DELETED. Then `confirmName` must equal the name exactly (400 `badField("confirmName", ...)`).
   2. Every member (`members.findByBusinessId`) goes through `removeMember`, one at a time.
   3. Invites by `businessId` are deleted (pending and used alike; used ones are only history).
   4. Every linked account with this `businessId` and no `deletedAt` gets `deletedAt`, `updatedAt` and a raised `version` (the same update `businessDelete` uses). Their `linked_account_devices` rows are deleted, and so are `workspace_members` and `workspaces` by `businessId`.
   5. The Business is saved last as the tombstone: status DELETED, `deletedAt`, `updatedAt`, with `contactPhoneEnc`, `logoUrl` and `policy` null.
   6. Staff audit `business.delete` (THEJA) with the reason.
   - **Not one transaction**: `removeMember` already runs its own, and device wipes happen outside it. With the tombstone written last, a failure part-way leaves the Business visible and not DELETED, so staff can simply run the delete again. Each step is safe to repeat.
   - *Alternative:* mark DELETED first. Rejected: a failure part-way would then 404 the retry and leave members behind.

6. **What "refused with business-deleted" means in practice.** After deletion every former member is a removed member: DISABLED and without `businessId`. Their sign-in, refresh and console sign-in therefore fail the way they fail for any removed member (today's codes), not with `/problems/business-deleted`. `business-deleted` is the defensive answer for anything still pointing at a DELETED Business: a membership left by a failed or concurrent delete, or an invite used during it.
   - Changes:
     - `refusal(business, member)` checks DELETED before SUSPENDED and throws `BUSINESS_DELETED`.
     - `prepareJoin` refuses DELETED too.
     - `consoleCheck` already ends in `refusal`.
   - Tests for that answer insert such a membership directly.
   - Confirmed with the user: keep the removed-member answer for former members.

7. **Theja Admin writes on a deleted Business.**
   - The write paths (profile update, plan, limits, suspend/resume, transfer, resend invite) share the existing `business(id)` lookup. A second helper, `liveBusiness(id)`, adds `.filter(b -> b.status() != DELETED)` and returns 404 `BUSINESS_NOT_FOUND`.
   - Reads keep `business(id)`.
   - The list filter `deletionRequested=true` adds `Criteria.where("deletionRequestedAt").ne(null)`.

8. **Counts.**
   - `DailyStatsService.businesses` filters DELETED out of the `findAll` result before counting (status, seats, workspaces at limit).
   - `AdminAnalyticsService`'s per-day Businesses criteria adds `status ne DELETED`.
   - The dashboard reads the same snapshot and live aggregate, so it follows.

9. **Errors.** `ErrorCode.DELETION_ALREADY_REQUESTED` (409) and `BUSINESS_DELETED` (403), each with a one-line detail. The OpenAPI annotations name both on the new and affected endpoints, and `docs/openapi.yaml` is regenerated by `OpenApiDocTests`.

## Risks / Trade-offs

- **Partial delete on failure** → it can be retried; the tombstone is written last (Decision 5).
- **Many members** → removed one at a time with `concatMap`. Fine for the Business sizes we expect (tens to low hundreds); it stays non-blocking.
- **Support email lost** → only logged, like other notification emails. Theja Admin still shows `deletionRequestedAt` and the filter, so no request is invisible.
- **The reason is free text from the customer** → it's HTML-escaped by `render` and not logged; the audit keeps it as the audit reason, like other Business reasons.

## Open Questions

None. Decision 6 was confirmed: former members get today's removed-member answer, and `/problems/business-deleted` is the defensive check for anything still pointing at a DELETED Business.
