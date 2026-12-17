# Spec Delta

## Purpose

Sends user emails: sign-in codes within the request (so a failure is reported), welcome and new-device emails from events after the triggering change is committed, without blocking or failing the request.

## ADDED Requirements

### Requirement: Sign-in code sent within the request
`POST /v1/auth/email/start` SHALL send the code before answering (awaiting the email sender without blocking a thread). A 202 SHALL mean the code was handed to the sender. If sending fails, the stored code SHALL be deleted and the response SHALL be 503 `/problems/email-unavailable`.

#### Scenario: Code requested
- **WHEN** `POST /v1/auth/email/start` returns 202
- **THEN** one code email has been handed to the sender

#### Scenario: Email provider fails
- **WHEN** the email sender fails for the code email
- **THEN** the response is 503 `/problems/email-unavailable` and no code is stored for that email

### Requirement: Emails from events after commit
A welcome email on sign-up and a new-device email SHALL be sent by listeners of application events. An event raised inside a database transaction SHALL be handled only after that transaction commits and never if it rolls back. Sending SHALL NOT block or fail the request.

#### Scenario: Sign-up committed
- **WHEN** a new user is created
- **THEN** one welcome email is sent to that user's address

#### Scenario: Rolled back
- **WHEN** the transaction that raised a sign-up event rolls back
- **THEN** no welcome email is sent

#### Scenario: New device
- **WHEN** a user signs in on a new install
- **THEN** a new-device email is sent to the user's address
