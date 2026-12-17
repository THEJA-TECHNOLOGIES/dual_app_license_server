# Design

## Context

After `code-structure-cleanup`, `UserService` owns finding, linking and creating users, and `AuthService` owns sign-in flows. Email sign-in already uses `EmailIntent` (`SIGN_IN`, `SIGN_UP`).

## Goals / Non-Goals

**Goals:** no silent account creation from Google/Apple; one-tap "create account?" after a failed sign-in; no email-less users.

**Non-Goals:** changing email sign-in; merging accounts.

## Decisions

- **Intent type** reuses `EmailIntent`, renamed `SignInIntent` (shared by email and social).
- **Matching user** = identity `(provider, sub)`, else a user with the token's verified email. `SIGN_IN` links in the second case (existing behaviour); `SIGN_UP` treats both as "exists" (409).
- **Sign-up token**: 32 random bytes (base64url) returned once; stored as SHA-256 id in `sign_up_tokens` with provider, subject, email and `expiresAt` (TTL index, 10 minutes). Issued only when the ID token had a verified email, because without one sign-up would fail anyway. Consumed with an atomic `findAndRemove` on id and `expiresAt > now`.
- **`/oauth/sign-up`**: consume token, then the same path as `SIGN_UP` (409 if the account appeared meanwhile, create otherwise), then device registration and tokens.
- **Email required**: `UserService.create` refuses an identity without a verified email with 422 `/problems/email-required`, so no path can create an email-less user. Apple returning users still sign in by `sub` with no email claim.
- **Errors**: `ACCOUNT_NOT_FOUND` (404, shared with email; social adds `signUpToken`), `ACCOUNT_EXISTS` (409, shared), `INVALID_SIGN_UP_TOKEN` (401), `EMAIL_REQUIRED` (422).

## Risks / Trade-offs

- Account enumeration via social `SIGN_IN`/`SIGN_UP` is limited: the caller needs a valid ID token for that account.
- Existing Apple users without email (created before this change) keep working; they can never be re-created.
