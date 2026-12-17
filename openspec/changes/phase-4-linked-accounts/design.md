# Design

## Context

Additive; CLAUDE.md change discipline. Reuses `UserService`, `PlanProperties.limits`, `ErrorCode`/`ApiException`, `RateLimiter`/`SignInBudget`, MapStruct, `RequiredProductionSettings`.

## Decisions

- **Document:** `LinkedAccount` record (`@Builder @With`), `id` is the app's UUID (also `_id`, so it is global: another user's id is found and answered 404). Index `userId_updatedAt`; TTL `deletedAt_ttl` 90 days.
- **Validation:** bean validation on the request (`type` required, `color` `#RRGGBB`, `domain` host pattern and max 253, `identifier` max 100, `order` and `version` required); the service checks the id is a UUID, the label is 1-60 characters after trimming, and the type/domain rule (CUSTOM needs a domain, others must not have one), answering 400 with field errors.
- **Create vs update:** `PUT` reads the id. Missing: check `countByUserIdAndDeletedAtIsNull` against `limits(plan).maxLinkedAccounts` (-1 unlimited) → 409 `/problems/plan-limit` with `limit`, else insert (a concurrent insert of the same id retries as an update). Found for another user: 404. Tombstone: returned as is. Live: one atomic `findAndModify` matching `id, userId, deletedAt null, version < incoming`; no match means stale, so the stored copy is returned unchanged.
- **Delete:** atomic update `deletedAt = now, updatedAt = now, version + 1` for a live own row; an already deleted own row is a no-op 204; otherwise 404.
- **Sync:** `GET` without `since` returns live rows by `order`, `full: true`. With `since` (within 90 days) returns rows with `updatedAt >= since` (">=" so a write at the boundary is never missed; repeats are harmless because the app applies by version), tombstones as `{id, deletedAt, version}`, `full: false`. `serverTime` is read before the query.
- **Order:** `updateFirst` per entry on own live rows whose `order` differs (`order`, `updatedAt`, `version + 1`), so devices applying only higher versions see the move; unknown ids ignored.
- **Delete all:** `deleteByUserId`, hard delete.
- **Rate limit:** `SignInBudget.LINKED_ACCOUNT_WRITE` 600/h per user on every write.
- **Encryption:** `DataCipher` uses `AES/GCM/NoPadding`, 12-byte random IV, 128-bit tag; a new `Cipher` per call. The response mapper decrypts with `@Context DataCipher`. Plain identifiers never appear in logs or `toString`.
- **Key:** `RequiredProductionSettings` requires `app.data-key` under `prod`; `DataCipher` rejects a key that is not 32 bytes in any profile; outside `prod` a missing key is replaced by a random one with a WARN.

## Risks / Trade-offs

- Two concurrent creates can pass the count and exceed the limit by one; the next create is refused. Acceptable.
- A random dev key makes previously stored dev identifiers undecryptable after restart (decryption then fails for those rows); acceptable for dev.
