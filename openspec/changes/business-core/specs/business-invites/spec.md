# Spec Delta

## Purpose

Inviting people to a Business and joining it.

## ADDED Requirements

### Requirement: Invite members
`POST /v1/business/invites` (Owner or Admin) SHALL invite 1 to 50 emails, reporting `EMAIL_IS_PERSONAL` or `ALREADY_MEMBER` per email while sending the others; only the Owner SHALL invite ADMIN or BILLING and nobody OWNER. When the new invites do not fit the free seats the whole request SHALL be 409 `/problems/not-enough-seats` with `freeSeats` and `needed`. Re-inviting a pending email SHALL replace its token and reset 7 days.

#### Scenario: Not enough seats
- **WHEN** an Admin invites 2 emails with 1 free seat
- **THEN** the response is 409 with `freeSeats` 1 and `needed` 2 and no invite is sent

### Requirement: Preview and revoke
`GET /v1/business/invites/{token}` (public) SHALL show the Business name, masked email, role, inviter name, `expiresAt` and status `VALID`, `EXPIRED` or `USED`; an unknown token SHALL be 404. `DELETE /v1/business/invites/{id}` (Owner or Admin) SHALL revoke a pending invite and free its seat.

#### Scenario: Used invite
- **WHEN** the invited person has joined
- **THEN** the preview status is `USED`

### Requirement: Join at sign-up
A sign-up (email, Google, Apple or `/v1/auth/oauth/sign-up`) whose verified email has a pending invite SHALL create a BUSINESS user with `businessId`, the Business plan and a member row (role from the invite), and use up the invite, in one transaction. A SUSPENDED Business SHALL be 403 `/problems/business-suspended`. An expired invite SHALL be ignored, except 410 `/problems/invite-expired` when the request carries its `inviteToken`.

#### Scenario: Owner joins
- **WHEN** the invited Owner signs up with Google
- **THEN** the user is BUSINESS with an OWNER membership and the token has `ed`, `biz` and `brole`

### Requirement: Re-invited removed member
Signing in or up with the email of a removed (disabled) member who has a pending invite SHALL re-activate that same user as a member of the inviting Business.

#### Scenario: Re-activate
- **WHEN** a removed member is re-invited and signs in
- **THEN** the same user id is ACTIVE again with a new membership
