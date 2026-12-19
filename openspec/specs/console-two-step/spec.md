# console-two-step Specification

## Purpose

TBD - created by archiving change server-gaps. Update Purpose after archive.

## Requirements

### Requirement: Console 2-step sign-in
A console user SHALL be able to set up, enable and disable TOTP; with it on, console email sign-in SHALL return a pending token that `POST /v1/auth/console/totp` exchanges for tokens (wrong code 401 `/problems/invalid-totp`, 5 tries). App sign-in SHALL be unchanged. Theja Admin OWNER or SUPPORT SHALL reset it, audited.

#### Scenario: TOTP asked only when on
- **WHEN** a console user with 2-step on verifies their email code
- **THEN** the answer is `next: TOTP` with a pending token instead of tokens
