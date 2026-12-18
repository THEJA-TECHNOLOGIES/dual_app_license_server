# Tasks

## 1. Plans
- [x] 1.1 Business plans in `app.plans` and `PlanProperties.Plan`

## 2. Documents
- [x] 2.1 `Business`, `BusinessMember`, `BusinessInvite`, repositories, indexes; `User.businessId`

## 3. Dev onboarding
- [x] 3.1 `BusinessService.onboard`, `POST /dev/businesses` behind `app.dev-tools.enabled`, prod check, `BusinessOwnerInvitedEvent`

## 4. Invites
- [x] 4.1 Preview, invite (seats, per-email results, resend), revoke; `MemberInvitedEvent`

## 5. Joining
- [x] 5.1 Join at sign-up in one transaction; `inviteToken` and 410; re-activation of removed members

## 6. Member sign-in rules
- [x] 6.1 Sign-in, complete, refresh and token check refuse suspended members and Businesses

## 7. Console sign-in
- [x] 7.1 `client` on email start/verify; WEB platform; device limit and licenses ignore WEB

## 8. Members and profile
- [x] 8.1 `/v1/business` profile, members, roles, suspend/resume, remove, transfer

## 9. What Dual App sees
- [x] 9.1 `biz`/`brole` claims, `/v1/me` business, personal-only linked accounts

## 10. Emails
- [x] 10.1 Invite events handled by the email listener; tokens hidden in `toString`

## 11. Docs and checks
- [x] 11.1 docs/design.md and CLAUDE.md Business parts; `docs/openapi.yaml` regenerated
- [x] 11.2 Full `./mvnw verify` green
