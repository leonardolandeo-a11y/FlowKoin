# ADR 0004: REST API conventions and the account API

- **Status:** accepted
- **Date:** 2026-12-28

## Context

Accounts are the first financial module exposed over HTTP. Categories, transactions and bills will follow the
conventions chosen here. The services already enforce ownership, versions and locking; the web layer only translates.

## Decisions

### 1. Resources

| Method and path | Request | Success |
|---|---|---|
| `POST /api/accounts` | `name`, `type`, `institution` (optional), `currency`, `openingBalance` | 201 and `Location` |
| `GET /api/accounts` | `?includeInactive=false` | 200, list |
| `GET /api/accounts/{id}` | | 200 |
| `PUT /api/accounts/{id}` | `name`, `institution`, `version` | 200 |
| `POST /api/accounts/{id}/deactivate` | `version` | 200 |
| `POST /api/accounts/{id}/reactivate` | `version` | 200 |
| `GET /api/accounts/{id}/balance` | `?date=` (default: today) | 200 |
| `GET /api/accounts/{id}/transactions` | `?startDate=&endDate=&page=0&size=20` | 200, page |

- An account is `id`, `name`, `type`, `institution`, `currency`, `openingBalance`, `active`, `createdAt`, `version`.
- `PUT` replaces the editable fields. `institution` must be present but may be `null`, so forgetting it does not clear
  it. *Rejected:* `PATCH`, which has to tell an absent field from a `null` one.
- A state change is a `POST` to an action, because it has rules of its own (locks, pending transactions). Repeating it
  is safe: requesting the current state changes nothing and returns it.
- The balance is a separate resource. It changes without changing the account's `version`, so including it would make
  the version misleading.
- *Rejected:* `/api/v1`. There is no second version, and one can be added when needed.

### 2. Money

Amounts are **decimal strings** with four decimals, such as `"100.5000"`, next to their `currency`. JavaScript reads
JSON numbers as binary doubles and cannot represent `999999999999999.9999`.

Requests should use strings too. A JSON number is accepted and read exactly, but the client may already have lost
digits before sending it. More than 4 decimals or 15 integer digits is an error; nothing is rounded.

### 3. Strict JSON

Unknown fields, numbers for enums and fractional versions are rejected in every endpoint, including authentication.
Dates are read in one place (`IsoDateReader`), for bodies and parameters. *Rejected:* the defaults, which read numbers
as days since 1970, accept arrays and take an empty parameter as a missing one. Ignoring unknown fields would hide
typing errors and make it look as if a `userId` had been accepted.

### 4. Concurrency

- Clients send the `version` they read. A different stored version gives 409 with type `stale-version`.
  *Rejected:* `ETag` and `If-Match`. Lists need the version in the body anyway, and proxies may weaken an `ETag`.
- **A response to a change shows the state that change produced.** The service returns the entity it wrote, and the
  controller maps it after the commit. *Rejected:* reading it again, which costs a query and may show the result of
  another request as if it were this one.
- Transactions, locks and retries stay in the services. Controllers are not transactional.
- **Every wait for an account lock is bounded** by `flowkoin.financial.lock-timeout` (5 seconds) and then answers 503.
  Renames and detail updates take no explicit lock, but their `UPDATE` still waits for a money movement that holds the
  row, so they set the same transaction-local limit. This costs one short statement per edit. After the wait
  PostgreSQL compares the version again: a money movement does not change it and the edit succeeds, while another edit
  does and gives 409.
  - *Rejected:* `SELECT ... FOR UPDATE` before the edit. It would hold the lock longer and add nothing to the version.
  - *Rejected:* `@FinancialOperation`. Its retry exists for deadlocks, and an edit locks a single row.
  - *Rejected:* a limit on every pooled connection. It is simpler, but would also change session, login and migration
    statements.

### 5. Collections

- A complete collection is `{"items": []}`; a page adds `page`, `size`, `totalElements` and `totalPages`.
  *Rejected:* a bare array, which cannot be extended, and Spring's `Page`, whose JSON is not a stable contract.
- `size` is at most 100 and `page` at most 10,000. *Rejected for now:* cursors, which need other queries.
- `startDate` is inclusive and `endDate` exclusive, as in the services. Dates are the text `yyyy-MM-dd`, between the
  years 1900 and 2100.
- "Today" is decided by the services with the injected `Clock` and `flowkoin.time-zone`, and the balance states its
  date.

### 6. Errors

RFC 9457 problem details:

| Status | Meaning |
|---|---|
| 400 | Invalid input. `errors` lists `field` and `message`, never the rejected value |
| 401, 403 | No valid session; missing or wrong CSRF token |
| 404 | The resource does not exist **or belongs to another user**; both answers are identical |
| 409 | Conflict with the current state |
| 422 | An idempotency key reused for a different request; see [ADR 0006](0006-transaction-api.md) |
| 413, 429 | Body too large; too many attempts |
| 500 | Unexpected. The cause is only logged |
| 503 | Lock timeout, or hashing at capacity. Rolled back; retry after `Retry-After` |

- `type` is set only when the status is not enough: `urn:flowkoin:problem:stale-version` (reload),
  `urn:flowkoin:problem:pending-transactions` (resolve them first), and those that later records add.
- `ResourceNotFoundException` and `InvalidRequestException` extend the JDK exceptions used before. Only the subtypes
  expose their message. Mapping `NoSuchElementException` itself would report bugs as 404.
- For the same reason any other `IllegalArgumentException` or `IllegalStateException` is a 500 since ADR 0006. Until
  then the first was a generic 400, which hid bugs as mistakes of the client.

### 7. Mapping

Responses are records built from entities outside the transaction, with open-in-view disabled. They read only loaded
fields and the IDs of lazy associations, so a page costs the same number of queries whatever its size. Showing a
category name needs a join in the query, not a getter in the mapper.

### 8. No OpenAPI yet

Superseded by [ADR 0007](0007-openapi.md).

The HTTP tests define the contract. springdoc would add a runtime dependency and a public description of the API
before any client needs it. Reconsider it, without its UI, with the first frontend or the next module.

## Consequences

- **Retrying `POST /api/accounts` can create a duplicate.** Names are not unique and there is no idempotency key. After
  a lost response, the client must list the accounts before trying again. An accidental duplicate can be deactivated
  but not deleted. Endpoints that move money must accept an idempotency key, which their services already support.
- A list with balances needs one request per account.
- History can only be filtered by date, and rows added between two requests can shift its pages.
- The limit applies to each lock wait, not to the whole request. Category edits set it since
  [ADR 0005](0005-category-api.md). Changing the category of a transaction does since
  [ADR 0006](0006-transaction-api.md). Edits of bills do not yet; they must before they are exposed.
- `urn:flowkoin` is not a registered namespace. Use a URL if the project gets a domain.
