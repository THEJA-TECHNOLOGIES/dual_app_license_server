# Design

## Staff email codes
`EmailCodeService` gains `startStaff`/`verifyStaff`. They reuse `otp_codes`, the pepper, the 10-minute TTL, 5 tries and the sign-in code email, but key the stored code by `sha256("staff:" + email)` and bind the HMAC to `"staff:" + email`. A user code is stored under a different key, so neither verifies on the other side, and both can be pending at once. `start` always answers 202; a failed send is only logged so the answer never shows who is staff. Rate limits: 100 per hour per IP, 5 per hour per email (same as users); verify 200 per hour per IP.

## Businesses
- Reads go straight to the Business repositories and `ReactiveMongoTemplate`; no Business caller checks (staff are not members).
- Onboarding reuses `BusinessService.onboard`, which now also refuses a Personal email (409 `/problems/email-is-personal`; a Business user stays `email-in-use`). The admin response drops the token.
- Plan change runs one transaction: Business `planCode`/`seats` and `updateMulti` of members' `planCode`. Seats in use = members with `usesSeat` plus pending invites using a seat; `business-free` uses its included seats, so `seats` is stored but not compared.
- Limits: `LimitOverrides` replaced as given (null clears); nothing is deleted.
- Suspend/resume set `status`/`suspendedReason`; existing sign-in, refresh and token checks already refuse suspended Businesses.
- Transfer: same rules as the console (ACTIVE ADMIN or BILLING target; Billing needs a free seat); roles swap in one transaction.
- Resend Owner invite: only while the Business has no `ownerUserId`. With `ownerEmail`, or when no Owner invite is left, the pending Owner invite (and any old invite of that email) is replaced by a new one in one transaction; otherwise the pending one gets a new token and 7 days. `BusinessOwnerInvitedEvent` again.
- Transfer from Theja Admin is refused while no member is OWNER, so a pending Owner invite can't later make a second Owner.

## Notes
`notes` collection, index `targetType_targetId_createdAt`; newest first, 200 at most. The target must exist (404).

## Site health
Aggregations over `site_failures` by `receivedAt` window (default 7 days, max 90): `$group` per domain with counts, `$addToSet` users (counted, never returned), kinds, platforms and app versions. Site support is joined in memory by domain. `GET /v1/site-support` returns all entries with a weak ETag over their ids and `updatedAt`; `If-None-Match` gives 304.

## Roles
ops = OWNER, SUPPORT; money = OWNER, FINANCE; reads all roles unless stated.
