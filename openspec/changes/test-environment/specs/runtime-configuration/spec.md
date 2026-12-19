# Spec Delta

## ADDED Requirements

### Requirement: Test profile shares the deployed-server checks
Under profile `test`, startup SHALL fail naming each missing required setting, exactly as under `prod`, and the service SHALL never use a random signing key, data key or code pepper, or the logging email sender.

#### Scenario: Missing setting on the test server
- **WHEN** the service starts with profile `test` and no `APP_JWT_SIGNING_KEY`
- **THEN** startup fails with an error naming `APP_JWT_SIGNING_KEY`

#### Scenario: All settings present on the test server
- **WHEN** the service starts with profile `test` and every required setting
- **THEN** startup completes and email is sent through SMTP

### Requirement: Test profile serves API docs and allows dev tools
Under profile `test`, the service SHALL serve `/v3/api-docs` and Swagger UI and SHALL allow `app.dev-tools.enabled=true`; under `prod` both SHALL stay off and dev tools SHALL still fail startup.

#### Scenario: Swagger on the test server
- **WHEN** a client requests `/v3/api-docs` from a service running with profile `test`
- **THEN** the API document is returned

#### Scenario: Dev tools under prod
- **WHEN** the service starts with profile `prod` and `app.dev-tools.enabled=true`
- **THEN** startup fails

### Requirement: Per-environment defaults live in profile files
Non-secret per-environment values (site URL, email links, CORS origins, admin email domain, secure admin cookie) SHALL come from the profile file of `test` or `prod`, and an environment variable SHALL override any of them.

#### Scenario: Profile default
- **WHEN** the service starts with profile `test` and no `APP_MAIL_SITE_URL`
- **THEN** staff invites link to `https://test-dualapp.theja.in/admin`

#### Scenario: Environment override
- **WHEN** the service starts with profile `prod` and `APP_MAIL_SITE_URL=https://example.org`
- **THEN** staff invites link to `https://example.org/admin`
