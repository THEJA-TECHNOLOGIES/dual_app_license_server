# Spec Delta

## Purpose

Keeps uniqueness, lookup and expiry guarantees in MongoDB by declaring every index on its document class, so each environment gets them at startup without a migration runner.

## ADDED Requirements

### Requirement: Declared indexes exist at startup
The service SHALL create at startup every index declared on its documents: unique `users.email` only where an email is present, unique `identities.(provider, subject)`, `identities.userId`, unique `devices.(userId, installId)`, unique `refresh_tokens.tokenHash`, `refresh_tokens.familyId`, and TTL indexes on `expiresAt` (expire at that instant) for `refresh_tokens`, `otp_codes`, `pending_sign_ins`, `rate_limits` and any later expiring collection.

#### Scenario: Fresh database
- **WHEN** the service starts against an empty database
- **THEN** each of these indexes exists with its unique, partial or TTL option

#### Scenario: Users without email
- **WHEN** two users without an email are stored
- **THEN** both are accepted by the email index
