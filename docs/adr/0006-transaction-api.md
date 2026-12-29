# ADR 0006: Transaction API

- **Status:** accepted
- **Date:** 2026-12-29

## Context

Transactions move money, so a lost response must never lead to paying twice. The services already guarantee this with
idempotency keys, locks and retries ([ADR 0001](0001-transaction-lifecycle-and-integrity.md)). This record covers how
that is exposed over HTTP, following the conventions of [ADR 0004](0004-rest-api-conventions.md). The locking order,
the retries and the stored fingerprints do not change.

## Decisions

### 1. Resources

| Method and path | Request | Success |
|---|---|---|
| `POST /api/transactions` | `type`, `accountId`, `categoryId`\*, `amount`, `transactionDate`, `description`\*, `status` | 201 or 200 |
| `POST /api/transactions/transfers` | `accountId`, `destinationAccountId`, `amount`, `transactionDate`, `description`\* | 201 or 200 |
| `GET /api/transactions` | `?startDate=&endDate=&page=0&size=20` | 200, page |
| `GET /api/transactions/{id}` | | 200 |
| `POST /api/transactions/{id}/confirm` | | 200 |
| `POST /api/transactions/{id}/cancel` | `reason` | 200 |
| `POST /api/transactions/{id}/reverse` | `reason` | 200 |
| `PUT /api/transactions/{id}/category` | `categoryId`, `version` | 200 |

\* Optional.

- Transfers have their own endpoint because their fields differ and they are always confirmed. *Rejected:* one body
  whose required fields depend on `type`.
- `status` (`PENDING` or `CONFIRMED`) is required. A default could move money that the client did not mean to move.
- `categoryId` must be present when it is changed, even as `null`, so that forgetting it does not remove it.
- The representation is the one of the account history, extended with `confirmedAt`, `cancelledAt`,
  `cancellationReason`, `reversedAt` and `reversalReason`. That history gains the same fields; none changed or was
  removed. The key, the fingerprint and the source stay internal. `confirmedAt` can be `null` on rows older than the
  audit columns.

### 2. The `Idempotency-Key` header

Both registrations require it: exactly once, with 16 to 100 letters, digits, hyphens or underscores. A UUID is
recommended. It is case-sensitive, belongs to the user, and is shared by every kind of registration, so the key of an
expense cannot be used for an income, a transfer or a bill payment.

| Situation | Response |
|---|---|
| First request | 201 and `Location` |
| Same key and same request | 200 and the original transaction |
| Same key and different request | 422 `idempotency-conflict` |
| Missing, malformed or repeated header | 400 |
| Same key while the first request is running | Waits for it, then 200; 503 after the lock limit |
| The first request failed | The key is free: the same request can succeed later |

**A replay returns the transaction as it is now, not a copy of the first response.** If it was reversed or recategorized
since, the replay shows that. The status code tells both cases apart. *Rejected:* storing responses. It needs a table
with an expiry, repeats data that can be outdated, and would show as confirmed a movement that no longer counts.

- 422 follows the IETF draft on this header (`draft-ietf-httpapi-idempotency-key-header`). Unlike a 409, reloading does
  not help: the client has a bug or must choose another key. The draft also asks for the key in quotes; this API takes
  it plain, and will reconsider that if the draft becomes a standard.
- A repeated header is rejected even when both values are equal, because intermediaries may disagree on which counts.
- The fingerprint is compared after normalising the amount, so `10` and `10.00` are the same request. The description
  is compared exactly.
- **Stored fingerprints must keep their meaning.** Tests pin the canonical text and its hash. Adding a field to a
  registration changes it, and then needs a new format version that still recognises the previous one.

### 3. Lifecycle

Confirming, cancelling and reversing take no `version`. The row is locked and only some transitions are allowed, so an
outdated client cannot do harm. Repeating one returns the current state; cancelling or reversing again with another
reason is a conflict. *Rejected:* requiring the version, which would fail a confirmation because someone changed the
category.

Changing the category does take `version`, because it overwrites a value. It takes no account lock, since no balance
depends on it, but it now has the same limit for lock waits. Requesting the current category is a no-op.

### 4. Errors

| Status and type | Meaning |
|---|---|
| 409 `insufficient-funds` | The amount exceeds the lowest balance from its date onward |
| 409 `inactive-account` | An account involved is inactive |
| 409 `invalid-transition` | The current status does not allow it, or it was closed with another reason |
| 409 `bill-overpayment`, `cancelled-bill` | Confirming a pending bill payment that no longer fits |
| 409 `stale-version` | Changing the category with an old version |
| 400 | Impossible request: different currencies, the same account twice, a category of the other type |
| 404 | An account, category or transaction that is missing, foreign, or, for categories, inactive |

The details do not repeat amounts or balances. Each case has its own exception type. `IllegalArgumentException` and
`IllegalStateException` are no longer mapped as such: a library or a bug can throw them, and they are now a logged 500.

### 5. Responses and history

- A change returns the entity it wrote, with no second read. Times are cut to microseconds, the precision of
  PostgreSQL, so that a response equals a later read.
- The history of a user is ordered by date, creation time and ID, and read in one `REPEATABLE_READ` snapshot, like the
  history of an account, so a page and its total agree.

### 6. OpenAPI: yes, in a separate change

With four modules a published contract is worth having. A trial with springdoc 3.3.1 showed amounts as numbers instead
of strings, request bodies with the same class name merged into one, and no errors or session security. It needs
configuration and tests of its own, which should not be mixed with endpoints that move money.

## Consequences

- Clients must keep the key until they get an answer, and send it again with exactly the same request.
- Keys never expire, because they live in the transaction.
- After a 503 the client cannot know whether another request with the same key succeeded. Repeating it is always safe.
- Several rows can be inserted between two requests for different pages, so a transaction may repeat or be missed.
- Bill payments are confirmed on creation. Pending ones can only come from other writers, but their errors are mapped.
- Transactions can only be filtered by date.
