# Design

## Email
- `SmtpEmailSender` is active when `spring.mail.host` is not blank; `LoggingEmailSender` (non-prod) when it is. `application.yaml` keeps the host, so dev sends real mail; tests blank it in `src/test/resources/config/application.yaml`.
- Templates are read once from `templates/<name>.html`; each `${key}` is replaced with its HTML-escaped value in one pass. A key without a value fails the send (logged with the template name and key, never values).
- `JavaMailSender.send` blocks, so it runs on `boundedElastic`.
- Each send method takes the values its template needs. The listener fills what events don't carry (display name, device count, workspace names); the Owner invite event carries plan and seats.
- From: `app.mail.from`, else `spring.mail.username`.
- Signed out for safety: `TokenService` publishes an event only when the reuse actually revoked live tokens of the family, so presenting an already revoked token (after sign-out or removal) sends nothing.
- Email tests give `SmtpEmailSender` a capturing `JavaMailSender` (no new dependency).

## Account deletion
- Code via `EmailCodeService` under `delete:` (like `staff:`).
- Owner refused; a member is removed through the Business removal path first (seat, workspace roles, app devices wiped), without the console caller.
- Personal data removed; user kept as `DELETED` tombstone with personal fields cleared; email freed for a new sign-up.
- Admin delete: OWNER, step-up, audited with the masked email.

## Console 2-step
- `Totp` moves to `common/security` (used by admin and auth).
- Secret encrypted on `users`; enabling needs a good code; the replay guard is `consoleTotpLastStep`.
- Console email verify returns `{next: TOTP, pendingToken}` (stored hashed, 5 minutes, 5 wrong codes) when enabled.

## Product events
- `product_events` with a unique key on userId + type + day (IST) for once-per-day; insert errors (duplicates and failures) are swallowed and logged.
