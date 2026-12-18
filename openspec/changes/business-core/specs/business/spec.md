# Spec Delta

## Purpose

Business edition: plans, records and dev-only onboarding.

## ADDED Requirements

### Requirement: Business plans
`app.plans` SHALL include `business-free` (1 device, 2 workspaces, 5 linked accounts per workspace, 2 included seats), `business-plus` (unlimited devices, 4 workspaces, 10 per workspace) and `business-pro` (unlimited), all with desktop and sync, without login sync, and `max-linked-accounts` -1. A member's plan code SHALL be their Business's plan code.

#### Scenario: Member license
- **WHEN** a member of a business-plus Business requests a license
- **THEN** its `plan` is `business-plus`

### Requirement: Dev-only onboarding
`POST /dev/businesses` SHALL exist only when `app.dev-tools.enabled` is true, and startup under `prod` SHALL fail when it is true. It SHALL create an ACTIVE Business and an OWNER invite and publish `BusinessOwnerInvitedEvent`; an owner email that already has a user SHALL be 409 `/problems/email-in-use`.

#### Scenario: Dev tools off
- **WHEN** `app.dev-tools.enabled` is false
- **THEN** `POST /dev/businesses` is 404
