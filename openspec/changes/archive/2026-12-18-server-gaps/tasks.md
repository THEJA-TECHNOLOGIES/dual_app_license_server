# Tasks

## 1. Email
- [x] 1.1 `SmtpEmailSender`, template rendering, subjects, `app.mail` config, prod checks; remove `spring.mail.subject`
- [x] 1.2 Send methods carry template values; listener and events fill them; signed-out-for-safety trigger
- [x] 1.3 Tests: rendered emails, missing placeholder, sender switch

## 2. Account deletion
- [x] 2.1 Start and confirm with a `delete:` code; Owner refused; member removed; data removed; tombstone; email
- [x] 2.2 Theja Admin delete with step-up
- [x] 2.3 Tests

## 3. Console 2-step
- [x] 3.1 Setup, enable, disable; console sign-in TOTP step; `/v1/me` flag; admin reset
- [x] 3.2 Tests

## 4. Product events
- [x] 4.1 `product_events`, upgrade-viewed endpoint, limit hits
- [x] 4.2 Tests

## 5. Docs
- [x] 5.1 design.md and CLAUDE.md
- [x] 5.2 Full suite; docs/openapi.yaml
