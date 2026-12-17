# Spec Delta

## Purpose

Publishes the public key that verifies license (and access) tokens.

## ADDED Requirements

### Requirement: Public key set
`GET /.well-known/jwks.json` SHALL be public and return `{"keys": [...]}` with the public JWK of the current signing key (no private parts) and `Cache-Control: public, max-age=3600`.

#### Scenario: No private key material
- **WHEN** the JWKS is fetched without a token
- **THEN** it returns 200 and the key has no `d`
