# Design

## Context

Phase 2 (`phase-2-auth-devices`) added email-code sign-in that always answers 202 on start and creates a user on first verify. `AuthService.resolveUser` finds by identity, else links by verified email, else creates, inside a Mongo transaction. Rate limits run in `EmailCodeService.start` before anything is stored.

## Goals / Non-Goals

**Goals:**
- Refuse "sign in" for unknown emails and "sign up" for known ones before sending a code.
- Guarantee that a code requested for sign-in can never create an account.

**Non-Goals:**
- Changing Google/Apple sign-in (they still create on first use).
- Hiding whether an email has an account (the user chose explicit errors; see Risks).

## Decisions

- **`EmailIntent` enum** (`SIGN_IN`, `SIGN_UP`), required in the start request (400 if missing). Required rather than defaulted so an old client cannot silently get sign-up behaviour.
- **Order in `start`:** IP limit (100/h), email limit (5/h), then `users.findByEmail(normalized)`, then the intent check, then store + send. Refused requests consume limits, which caps how fast anyone can probe for accounts.
- **"Account exists"** means a `users` document with that email, whatever identities it has; a Google-only user signing in by email gets a code and the EMAIL identity is linked at verify (existing linking).
- **Intent stored on `OtpCode`** and returned by `verify` with the email (`VerifiedEmail(email, intent)`). A document without `intent` is read as `SIGN_IN` (fail closed: never creates).
- **No-create path:** `AuthService.completeSignIn(identity, device, mayCreate)`; Google/Apple pass `true`, email passes `intent == SIGN_UP`. With `mayCreate = false`, `linkOrCreate` finds by email or fails 404 `/problems/account-not-found` (the transaction aborts, nothing is written). A user deleted between start and verify is the only way to reach it.
- **`SIGN_UP` at verify when the user now exists** (created meanwhile, e.g. by Google): links as before rather than failing; the code proved the mailbox.
- **New problem types:** `/problems/account-not-found` (404), `/problems/account-exists` (409).

## Risks / Trade-offs

- **Account enumeration:** start now reveals whether an email has an account (404 vs 409 vs 202), which the phase 2 design avoided. Accepted by the user for clearer UX; mitigated by the existing limits (5 per email, 100 per IP per hour, applied before the lookup). Revisit in phase 6 hardening if abuse shows up.
- **Breaking request shape:** clients built against phase 2 must add `intent`; acceptable before launch.
