# email-delivery Specification

## Purpose

TBD - created by archiving change server-gaps. Update Purpose after archive.

## Requirements

### Requirement: SMTP email with templates
When `spring.mail.host` is set the server SHALL send email over SMTP using the HTML templates, with every placeholder filled with an HTML-escaped value and the configured subject; a missing value SHALL fail the send. Without a host it SHALL only log (outside prod).

#### Scenario: Rendered email
- **WHEN** a welcome email is sent
- **THEN** it has the subject "Welcome to Dual App", the user's address and no `${` left

### Requirement: Signed out for safety
When a refresh-token reuse revokes live tokens of a family, the user SHALL be emailed after commit.

#### Scenario: Reuse
- **WHEN** a used refresh token is presented again
- **THEN** the family is revoked and a signed-out-for-safety email is sent
