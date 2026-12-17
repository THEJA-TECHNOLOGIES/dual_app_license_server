# Spec Delta

## ADDED Requirements

### Requirement: Profile shows plan limits
`GET /v1/me` SHALL return `limits` in the same shape as the license's `lim`, from the user's plan (free limits for an unknown plan code).

#### Scenario: Me has limits
- **WHEN** a free user calls `GET /v1/me`
- **THEN** `limits` is `{linkedAccounts: 2, devices: 1, desktop: true, sync: true, loginSync: false}`
