# Tasks

## 0. Staff email sign-in
- [x] 0.1 Staff codes in `EmailCodeService`; `/admin/v1/auth/email/start` and `/email/verify` replace `/google`
- [x] 0.2 Remove the admin Google decoder, `google-client-ids`, its prod check and secrets row; invite email text; docs
- [x] 0.3 Sign-in tests moved to email codes

## 1. Businesses
- [x] 1.1 List, detail, members, workspaces, audit
- [x] 1.2 Admin onboarding (no token; Personal email refused), profile edit

## 2. Plan and limits
- [x] 2.1 Plan and seats (members follow, one transaction); limit overrides

## 3. Status and Owner
- [x] 3.1 Suspend, resume, transfer Owner, resend Owner invite

## 4. Notes
- [x] 4.1 `notes` collection, list and create

## 5. Site health and support
- [x] 5.1 Aggregation and domain detail
- [x] 5.2 `site_support` upsert and `GET /v1/site-support` with ETag

## 6. Docs and tests
- [x] 6.1 design.md and CLAUDE.md
- [x] 6.2 Tests for each section
- [x] 6.3 Run the tests; regenerate docs/openapi.yaml
