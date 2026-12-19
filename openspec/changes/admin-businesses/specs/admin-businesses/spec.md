## ADDED Requirements

### Requirement: Business list and detail
Staff SHALL list Businesses (filters `q`, `plan`, `status`; paged) with Owner email or masked pending invite email, plan, seats, workspaces, linked accounts and status, and SHALL read one Business with masked contact phone, Owner, limits (plan, override, effective), policy, status and counts. Members, workspaces (identifiers masked; accounts only for OWNER and SUPPORT) and audit (both scopes; not VIEWER) SHALL be readable.

#### Scenario: Finance sees workspaces without accounts
- **WHEN** FINANCE reads a Business's workspaces
- **THEN** the workspaces are listed without linked accounts

### Requirement: Admin onboarding
OWNER and SUPPORT SHALL onboard a Business with a reason; the response SHALL contain the Business id and invite expiry and never the invite token. A Personal user's email SHALL be 409 `/problems/email-is-personal`; an email already in use 409 `/problems/email-in-use`. The action SHALL be audited `business.onboard`.

#### Scenario: No token
- **WHEN** staff onboard a Business
- **THEN** the response has no invite token and an audit event `business.onboard` exists

### Requirement: Plan, seats and limits
OWNER and FINANCE SHALL change plan and seats (seats at least those in use, else 409 `/problems/not-enough-seats`), updating every member's plan in one transaction without changing access times, and SHALL set or clear limit overrides (null clears, -1 unlimited) without deleting anything. Both SHALL be audited with before and after.

#### Scenario: Members follow the plan
- **WHEN** FINANCE moves a Business to `business-pro`
- **THEN** every member's `planCode` is `business-pro` and their next license carries the new limits

### Requirement: Status and Owner
OWNER and SUPPORT SHALL suspend and resume a Business, transfer its Owner to an ACTIVE Admin or Billing member (409 `/problems/owner-not-joined` while no member is OWNER),. Each SHALL be audited with the Business id.

#### Scenario: Transfer before join
- **WHEN** staff transfer the Owner of a Business whose Owner hasn't joined
- **THEN** it is 409 `/problems/owner-not-joined`

### Requirement: Owner invite resend
OWNER and SUPPORT SHALL resend the Owner invite only while the Owner hasn't joined (else 409 `/problems/owner-already-joined`). With `ownerEmail`, or when no Owner invite is left, a new invite for that email (checked like onboarding; 400 if neither) SHALL replace the pending one; otherwise the pending one SHALL be renewed. It SHALL be audited with the old and new email masked.

#### Scenario: Recover a gone invite
- **WHEN** the Owner invite has expired and been removed and staff resend with a new `ownerEmail`
- **THEN** a new Owner invite is emailed and the Owner can join with it

#### Scenario: Resend after join
- **WHEN** staff resend the Owner invite after the Owner joined
- **THEN** it is 409 `/problems/owner-already-joined`
