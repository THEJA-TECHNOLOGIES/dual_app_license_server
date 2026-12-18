# Proposal

## Why

Business admins need to run their Business day to day: set rules for members' apps, see and sign out members' devices, wipe a lost or departed member's phone, see who uses which linked account, review what happened, and see a dashboard.

## What Changes

- Business policy (`requireLock`, `allowedTypes`, `maxDevicesPerMember`): `GET/PUT /v1/business/policy`; allowed types also gate workspace linked accounts and workspace types; the member device limit is the smaller of plan and policy; license claim `pol` and `/v1/me` `business.policy` for members.
- Member detail `GET /v1/business/members/{userId}`, single-device sign-out and sign-out-all (app devices only).
- Remote wipe: `POST /v1/business/members/{userId}/wipe`; `Device.wipeRequestedAt`/`wipeDeliveredAt`; refresh of a wiped device answers 403 `/problems/device-wiped`; removing a member also wipes.
- Devices using a linked account (`linked_account_devices`): `PUT/DELETE /v1/linked-accounts/{id}/device` from Dual App; `devicesUsing` in workspace linked-account responses.
- Business audit log (`audit_events`, append-only): 22 actions recorded after each successful write; `GET /v1/business/audit` and CSV export.
- Live Business stats `GET /v1/business/stats`.

Out of scope: Theja Admin API, invoices and seat billing, console TOTP, Business deletion requests, login sync, nightly stats jobs.

## Capabilities

### New Capabilities
- `business-policy`: policy, its enforcement and delivery to members.
- `member-devices`: member detail, sign-out, remote wipe and devices using a linked account.
- `business-audit`: audit events, listing and export.
- `business-stats`: dashboard numbers.

### Modified Capabilities
- None archived (Business core and workspaces are not archived yet).

## Impact

- New: `business/AuditEvent`, `AuditEventRepository`, `AuditService`, `AuditController`, `linkedaccount/LinkedAccountDevice` and repository, DTOs.
- Changed: `Business`, `Device`, `DeviceService`, `SessionService`, `TokenService`, `LicenseService`, `MembershipService`, `BusinessService`, `WorkspaceService`, `LinkedAccountService`, controllers (audit context), `ErrorCode`, docs.
