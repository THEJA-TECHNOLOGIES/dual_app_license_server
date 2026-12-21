# Tasks

- [x] 1.1 Align `LicenseService`, `SubscriptionService.activePeriodEnd`, `LicenseProperties`, and `application.yaml` to use subscription `currentPeriodEnd` and `7d` grace (plus `LicenseTests`).
- [x] 2.1 Add `Subscription.Source.COMPLIMENTARY` and `lifetime` field; update `SubscriptionService` (`applyUserPlan`, `activePeriodEnd`, `grantComplimentary`, `revokeComplimentary`, `expireComplimentary`, `renewRecurringComplimentary`).
- [x] 2.2 Hook complimentary expiry & recurring renewal into `SubscriptionExpiryJob`.
- [x] 3.1 Add `OWNER`-only grant/revoke endpoints and `complimentarySubscription` detail field in `AdminUserController` / `AdminUserService` and `AdminBusinessController` / `AdminBusinessService` (with `StaffAuditService` recording and no TOTP).
- [ ] 4.1 Add tests for Personal and Business complimentary subscriptions (grant `FIXED`/`RECURRING`/`LIFETIME`, revoke, expiry/renewal job, license issuance, and `OWNER`-only access).
- [ ] 4.2 Regenerate `docs/openapi.yaml` via `OpenApiDocTests` and run `./mvnw test` / `./mvnw verify` (when Docker is running).
