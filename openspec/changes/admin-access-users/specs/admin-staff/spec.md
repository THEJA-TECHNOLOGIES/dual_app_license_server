## ADDED Requirements

### Requirement: Staff management
Only OWNER SHALL list staff, invite (INVITED, email in the allowed domain, invite email with `app.admin.console-url`), change role or status (step-up; disabling revokes sessions) and remove (step-up; INVITED deleted, ACTIVE disabled). The last ACTIVE OWNER SHALL not be demoted, disabled or removed (409 `/problems/last-owner`); staff SHALL not change themselves (409 `/problems/self-change-not-allowed`). Each action SHALL be audited.

#### Scenario: Last Owner
- **WHEN** an OWNER tries to demote, disable or remove the only ACTIVE OWNER
- **THEN** demoting, disabling or removing them is 409 `/problems/last-owner`
