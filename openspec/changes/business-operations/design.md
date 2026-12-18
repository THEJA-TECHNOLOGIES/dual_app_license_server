# Design

## Decisions

- **Policy** is embedded in `Business` (`policy`, null means defaults: no lock, all types, plan device limit). `MembershipService` exposes it to `DeviceService` (device limit) and `LicenseService` (`pol` claim), keeping bean dependencies one-way.
- **Workspace types**: a new workspace without `allowedTypes` gets the Business's allowed types (so it is a subset); explicit ones must be a subset (400). Narrowing the policy changes no workspace.
- **Wipe delivery** compares the refresh token's `createdAt` with the device's `wipeRequestedAt`: a token issued before the wipe answers 403 `/problems/device-wiped` (first time sets `wipeDeliveredAt`), so a new sign-in from the same install (which reuses and un-revokes the record, as the unique `userId + installId` requires) works normally.
- **Protection rules** for sign-out, sign-out-all and wipe: nobody acts on the Owner except the Owner on themself (409 `/problems/owner-change-not-allowed`); Admins can't act on other Admins (403); anyone may act on themself.
- **Devices using** rows are deleted in `DeviceService` wherever a device is revoked (remove, revokeAll, revokeAppDevices, wipe) and when a workspace linked account is deleted.
- **Audit context**: controllers write the caller's device id and IP (`@ClientAddress`) into the Reactor context; `AuditService.record(...)` reads them, resolves actor name, role (Business role, else the workspace role, else MEMBER) and device label, and inserts the event in the same flow, so a failed insert fails the request. No update or delete methods exist. `member.join` is recorded inside the join transaction.
- **Audit listing**: last 365 days only; `userId` matches actor or target; `q` is a case-insensitive literal match on actor name or target label; page/size (max 100) with `total`. CSV export: same filters, 10,000 rows max, 10 per hour per Business, spreadsheet-formula cells escaped.
- **Stats** are computed live per request; days are those of `user_activity_days`, which are IST (`UserActivityDay.ACTIVITY_ZONE`, Asia/Kolkata) dates; the zone is a constant, not a property.

## Risks / Trade-offs

- Audit and stats queries scan by `businessId` (indexed) and member ids; fine at current sizes.
- A wipe of a device that never reconnects stays pending forever (shown as such in the member detail).
