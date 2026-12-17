# Spec Delta

## Purpose

The user's display name and edition: required name at sign-up, editing it, and exposing both.

## ADDED Requirements

### Requirement: Display name at sign-up
Every user created by a sign-up SHALL have a `displayName`, trimmed, 1 to 80 characters.

#### Scenario: Email sign-up with a name
- **WHEN** a `SIGN_UP` code is verified with `displayName` "  Asha Rao  "
- **THEN** the user is created with display name "Asha Rao"

### Requirement: Email sign-up name
`/v1/auth/email/verify` SHALL take `displayName` when the code was requested with `SIGN_UP` and ignore it for `SIGN_IN`. A missing or invalid name SHALL give 400 with a `displayName` field error and SHALL NOT use up the code.

#### Scenario: Email sign-up without a name
- **WHEN** a `SIGN_UP` code is verified without `displayName`
- **THEN** the response is 400 with an `errors` entry for `displayName` and the same code still works with a name

### Requirement: Social sign-up name
Google/Apple `SIGN_UP` and `POST /v1/auth/oauth/sign-up` SHALL use the request's `displayName`, else the provider's name (Google's `name` claim, kept in the sign-up token), else answer 400 with a `displayName` field error.

#### Scenario: Social sign-up name sources
- **WHEN** a Google sign-up sends `displayName`
- **THEN** that name is used; without it Google's `name` claim is used; with neither the response is 400 for `displayName`

### Requirement: Profile returns name and edition
`GET /v1/me` SHALL return `displayName` (null for users created before names existed) and `edition`; the sign-in response's `user` SHALL return `displayName`.

#### Scenario: Me after sign-up
- **WHEN** a newly signed-up user calls `GET /v1/me`
- **THEN** the response has their `displayName` and `edition` `PERSONAL`

### Requirement: Edit display name
`PATCH /v1/me` with `{displayName}` SHALL apply the same rules, save the trimmed name and return the updated profile; an invalid name SHALL give 400 with a `displayName` field error and change nothing.

#### Scenario: Valid edit
- **WHEN** the user sends `PATCH /v1/me` with `displayName` " New Name "
- **THEN** the response and later `GET /v1/me` show "New Name"

#### Scenario: Invalid edit
- **WHEN** the user sends a blank or 81-character name
- **THEN** the response is 400 with a `displayName` field error and the name is unchanged

### Requirement: Edition
Every user created by a sign-up SHALL have `edition` `PERSONAL` (`BUSINESS` exists but nothing sets it). Access tokens SHALL carry the user's edition as claim `ed`.

#### Scenario: Token claim
- **WHEN** a new user signs up
- **THEN** the access token has `ed` = `PERSONAL`
