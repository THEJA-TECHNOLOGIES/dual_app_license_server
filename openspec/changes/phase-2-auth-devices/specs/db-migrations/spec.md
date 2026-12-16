# Spec Delta

## ADDED Requirements

### Requirement: Versioned startup migrations
The service SHALL apply pending migrations in id order at startup, record each applied id in the `migrations` collection, never re-apply a recorded id, and SHALL NOT report ready until all have succeeded.

#### Scenario: Fresh database
- **WHEN** the service starts against an empty database
- **THEN** all migrations run in order, each is recorded, and the auth indexes (including TTL indexes) exist

#### Scenario: Restart
- **WHEN** the service restarts with all migrations recorded
- **THEN** no migration runs again

#### Scenario: Failing migration
- **WHEN** a migration fails
- **THEN** startup fails and the migration is not recorded
