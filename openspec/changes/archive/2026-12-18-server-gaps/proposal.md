# Proposal

## Why

Before analytics, the server has gaps: emails are only logged, users can't delete their account (a store requirement), the Business console has no second factor, and the upgrade funnel has no data.

## What Changes

- Real email over SMTP (`SmtpEmailSender`, Spring `JavaMailSender`) with the HTML templates in `src/main/resources/templates/`; `LoggingEmailSender` stays when `spring.mail.host` is blank (tests blank it). New `signed-out-for-safety` email when refresh-token reuse revokes a family.
- Account deletion: `POST /v1/me/deletion/start` and `/confirm` (emailed code), Theja Admin `DELETE /admin/v1/users/{id}`; the user document stays as a tombstone (`DELETED`).
- Optional console 2-step sign-in (TOTP) per user; `POST /v1/auth/console/totp`; Theja Admin reset.
- Product events (`product_events`): `POST /v1/events/upgrade-viewed`, and device/plan limit hits recorded server-side.

Out of scope: billing emails (wait for billing), support-received (waits for a support endpoint).

## Capabilities

### New Capabilities
- `email-delivery`: SMTP sender, templates, subjects, signed-out-for-safety trigger.
- `account-deletion`: self-service and admin deletion, tombstone.
- `console-two-step`: console TOTP setup, sign-in step, admin reset.
- `product-events`: upgrade views and limit hits.

### Modified Capabilities
- None archived.

## Impact

- `notification`: `SmtpEmailSender`; `EmailSender` methods gain the values the templates need; listener and events carry them.
- `user`/`auth`: deletion and console 2-step; `Totp` moves to `common/security`.
- `common/security/TokenService`: publishes the reuse event.
- New `analytics`-free `product_events` writes in `user` (events endpoint) and at the limit checks.
- Config `app.mail.*`; prod requires `app.mail.from` and `spring.mail.host`.
- No new dependencies.
