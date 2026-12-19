# account-deletion Specification

## Purpose

TBD - created by archiving change server-gaps. Update Purpose after archive.

## Requirements

### Requirement: Account deletion
A signed-in user SHALL delete their account with an emailed code; a Business Owner SHALL be refused (409 `/problems/owner-must-transfer`); a member SHALL first be removed from the Business. Devices, tokens and Personal data SHALL be removed, the user SHALL remain as a DELETED tombstone without personal fields, the email SHALL be free again, and an account-deleted email SHALL be sent. Theja Admin OWNER SHALL do the same with step-up, audited.

#### Scenario: Deleted user
- **WHEN** a user confirms deletion with the right code
- **THEN** they can't sign in and the same email signs up as a new user
