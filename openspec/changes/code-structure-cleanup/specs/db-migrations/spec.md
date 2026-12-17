# Spec Delta

## REMOVED Requirements

### Requirement: Versioned startup migrations
**Reason**: Nothing is deployed and there is no data to migrate; indexes are declared on the documents instead (capability `db-indexes`).
**Migration**: None needed. Once the app is live with real data, schema or data changes go through versioned migrations again.
