# Spec Delta

## Purpose

Encrypts personal identifiers before they are stored.

## ADDED Requirements

### Requirement: Encrypted identifiers
Linked-account identifiers SHALL be stored encrypted with AES-256-GCM (random 12-byte IV per value) as `v1:` + base64(iv + ciphertext + tag), returned decrypted only to their owner, and never logged in plain text.

#### Scenario: Stored encrypted
- **WHEN** an item with identifier "+919876543210" is saved
- **THEN** the stored document holds a `v1:` value and not the plain identifier, and the API returns the plain identifier

### Requirement: Data key
The key SHALL come from `app.data-key` (env `APP_DATA_KEY`, base64 of 32 bytes). Under profile `prod` a missing key SHALL fail startup; a key that is not 32 bytes SHALL fail startup in any profile; outside `prod` a missing key SHALL be replaced by a random one with a warning.

#### Scenario: Prod without key
- **WHEN** the service starts with profile `prod` and no `APP_DATA_KEY`
- **THEN** startup fails naming `APP_DATA_KEY`
