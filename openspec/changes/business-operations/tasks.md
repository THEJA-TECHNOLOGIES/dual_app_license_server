## 1. Policy
- [x] 1.1 Business.policy, GET/PUT /v1/business/policy with bounds
- [x] 1.2 Allowed types gate workspace linked accounts and workspace types; member device limit; pol claim; /v1/me policy

## 2. Member detail and devices
- [x] 2.1 GET member detail; single-device sign-out; sign-out-all; protection rules

## 3. Remote wipe
- [x] 3.1 Device wipe fields; wipe endpoint; refresh 403 device-wiped; remove also wipes

## 4. Devices using a linked account
- [x] 4.1 linked_account_devices; PUT/DELETE device; cleanup on revoke and delete; devicesUsing in responses

## 5. Audit log
- [x] 5.1 audit_events and AuditService; record the 22 actions
- [x] 5.2 GET /v1/business/audit and CSV export

## 6. Stats
- [x] 6.1 GET /v1/business/stats

## 7. Docs and tests
- [x] 7.1 Tests for every step
- [x] 7.2 docs/design.md, CLAUDE.md, docs/openapi.yaml; full suite
