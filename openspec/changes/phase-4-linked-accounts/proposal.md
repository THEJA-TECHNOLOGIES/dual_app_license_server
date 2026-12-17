# Proposal

## Why

A linked account is one WhatsApp, Instagram, Facebook, Telegram or website login inside Dual App, with a label like "Work WhatsApp". The app saves it locally first and syncs a small record to the server, so a new device loads the list after sign-in. The server never stores passwords, cookies, chats or web logins. Personal users only for now (no workspaces).

## What Changes

- New `linkedaccount` package: `LinkedAccount` documents in `linked_accounts` (index on userId + updatedAt, tombstones expire 90 days after `deletedAt`).
- Identifiers (phone number or username) encrypted with AES-256-GCM by a `DataCipher` in `common/security`, stored as `v1:` + base64(iv + ciphertext + tag). Key `app.data-key` / `APP_DATA_KEY` (base64 of 32 bytes): required under `prod`, random with a WARN outside `prod`.
- Endpoints (access token): `GET /v1/linked-accounts` (live list or `?since=` changes including tombstones, `full: true` past 90 days), `PUT /v1/linked-accounts/{id}` (create within the plan's `maxLinkedAccounts`, else 409 `/problems/plan-limit`; update only with a higher version; deletes win; another user's id is 404), `DELETE /v1/linked-accounts/{id}`, `PUT /v1/linked-accounts/order`, `DELETE /v1/linked-accounts`. Writes limited to 600 per hour per user.
- CORS allows `PUT`. No account deletion is added (it must delete linked accounts when it comes).

## Capabilities

### New Capabilities
- `linked-accounts`: syncing the user's linked-account list.
- `data-encryption`: encrypting stored identifiers and the data key setting.

### Modified Capabilities
None.

## Impact

- Code: new `linkedaccount` package; `common/security/DataCipher`; `common/RequiredProductionSettings`; `common/exception/ErrorCode` (`PLAN_LIMIT`); `common/ProblemDoc`; `auth/SignInBudget` (write budget).
- Config: `app.data-key` (env `APP_DATA_KEY`), CORS `PUT`.
- API: five endpoints; `docs/openapi.yaml` regenerated.
