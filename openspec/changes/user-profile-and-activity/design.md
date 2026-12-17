# Design

## Context

Additive change to existing auth, user and device code; follows CLAUDE.md change discipline (smallest edits, no new layers).

## Decisions

- **Name rules in one place:** `UserService.requireDisplayName(raw)` trims and checks 1–80 characters, returning the trimmed name or throwing a 400 `ApiException` with `errors: [{field: "displayName", message}]`, the same shape as bean-validation errors. Used by email sign-up, social sign-up and `PATCH /v1/me`.
- **Email sign-up keeps the code:** `EmailCodeService.verify` takes a `beforeUse` callback that gets the intent of a matching code before it is deleted; `AuthService` checks the name there for `SIGN_UP`. A missing name is 400 and the code is neither consumed nor counted as a wrong attempt; a wrong code is still 401. For `SIGN_IN` the name is ignored.
- **Social names:** `SignInIdentity` carries the provider's `name` claim (Google; Apple's ID token has none). The name used is the request's non-blank `displayName`, else the provider's name; both pass the same rules. For `SIGN_UP` it is resolved after the "already exists" check (409 first). `/oauth/sign-up` reads the token, resolves the name (400 leaves the token usable), then consumes the token. `SignUpToken` stores the provider name.
- **Edition:** `User.Edition` nested enum like `Status`. `TokenService.issueAccessToken` takes the edition and writes `ed` next to `plan`; omitted when a pre-existing dev record has none.
- **OS version:** appended to `DeviceInfo` and `Device`; `seenAgain` refreshes it with the other reported fields.
- **Activity:** `SessionService` upserts `{userId, day}` with `$setOnInsert` only, fire-and-forget (subscribed, errors logged), after a successful sign-in or refresh. Unique index `userId_day_unique`, TTL `firstSeenAt_ttl` 400 days. A duplicate-key race between two upserts is just logged.
- **CORS:** `PATCH` added to the dev allowed methods so browsers can call `PATCH /v1/me`.

## Risks / Trade-offs

- Activity rows are best-effort; a lost row only affects analytics.
