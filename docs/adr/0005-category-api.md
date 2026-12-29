# ADR 0005: Category API

- **Status:** accepted
- **Date:** 2026-12-29

## Context

Categories are the second module exposed over HTTP. They follow [ADR 0004](0004-rest-api-conventions.md): sessions and
CSRF, 404 for other users' resources, strict JSON, `version` in the body, problem details. This record covers only what
is particular to them: unique names, and how they interact with transactions being registered.

## Decisions

### 1. Resources

| Method and path | Request | Success |
|---|---|---|
| `POST /api/categories` | `name`, `type` | 201 and `Location` |
| `GET /api/categories` | `?type=EXPENSE&includeInactive=false`, both optional | 200, list |
| `GET /api/categories/{id}` | | 200 |
| `PUT /api/categories/{id}` | `name`, `version` | 200 |
| `POST /api/categories/{id}/deactivate` | `version` | 200 |
| `POST /api/categories/{id}/reactivate` | `version` | 200 |

- A category is `id`, `name`, `type` (`INCOME` or `EXPENSE`), `active`, `version`.
- `type` cannot change: a foreign key ties it to the type of the transactions that use the category.
- There is no `DELETE`. Transactions refer to the category by ID, so its history survives renames, which show the new
  name in past records, and deactivation, which only prevents new use.
- The list is ordered by `LOWER(name)`, then `type`. The unique index covers exactly that pair, so there are no ties.
- `includeInactive` is the filter that accounts use. The list is complete, so a client that wants only inactive
  categories can select them by `active`. *Rejected:* `status=ACTIVE|INACTIVE|ALL`, a second convention for the same
  idea.

### 2. Unique names

A name is unique per user and type, ignoring case, and an inactive category keeps its name. The database index decides.
*Rejected:* looking for the name first, because two simultaneous requests could both find it free.

A conflict is 409 with type `urn:flowkoin:problem:duplicate-category`. It needs its own type because a rename can also
fail with `stale-version`, and the client must react differently. The index starts with the user, so another person's
names never cause a conflict or a wait, and the answer names neither the existing category nor its ID.

### 3. Duplicate prevention is not idempotency

| | Duplicate prevention (`POST /api/categories`) | Idempotency (registering a transaction with a key) |
|---|---|---|
| Identifies | The data: user, name and type | The request: a key chosen by the client |
| A repeated request | Fails with 409 | Succeeds with the original result |
| Tells whether the first attempt worked | No: someone may have created it earlier | Yes |
| After the resource changes | May create another one | Still returns the original |

After a lost response, 409 means only that the category exists; the client finds it in the list. If it was renamed in
the meantime, a late retry creates a second category with the old name. That is acceptable: no money depends on it, and
it can be deactivated. *Rejected for now:* an idempotency key, which would need a column and rules for its reuse.

The other writes: repeating a rename gives `stale-version`, so it is applied once but the answer differs. Repeating an
activation change is a no-op that returns the current state, unless the opposite change happened in between, which gives
`stale-version`.

### 4. Bounded waits

Every write sets the lock limit of ADR 0004 and answers 503 when it expires. There are two kinds of wait:

- **For a name.** Creating a category, or renaming one, waits for an open transaction that is taking the same name. No
  row can be locked beforehand because the other one is not visible yet, but `lock_timeout` covers this wait too.
- **For the row.** `name` belongs to a unique constraint that a foreign key could reference, so PostgreSQL takes its
  strongest row lock on a rename. It conflicts with the lock that registering a transaction takes on its category. A
  rename waits for an open registration and the reverse; both have the limit.

*Rejected:* `@FinancialOperation`. Its retry protects money movements, and a rename can simply be sent again.

### 5. Exchanging two names

PostgreSQL writes the new row first and checks the unique name afterwards. Two simultaneous renames that exchange names
can therefore each wait for the other. This deadlock is easy to reproduce, and a test forces it.

PostgreSQL detects it after `deadlock_timeout` (1 second by default) and aborts one rename, which answers 503. The
other one then finds that its name is still taken and answers 409. Both roll back completely, so neither category
changes. Two names can only be exchanged through a third, free name, one rename at a time.

*Rejected:* retrying the aborted rename, which could only end in 409 as well. *Rejected:* locking the user or all their
categories first. It would avoid the wait but make every category edit queue, and both renames would still fail.

### 6. Deactivation does not wait for registrations

Registering a transaction checks that the category is active but does not lock it, and deactivation changes no key
column, so neither waits for the other. A transaction that passed the check **may commit shortly after the
deactivation**. The result is the same as if it had been registered just before.

This is the existing behaviour, and it is deliberate: no balance or limit depends on whether a category is active. What
is guaranteed is that a registration starting after the deactivation has committed is rejected. Pending transactions
can still be confirmed, and repeating a registration by its key still returns the original.

*Rejected:* locking the category in both. Every movement in a category would wait for the others or for its edits, to
prevent something harmless. Accounts do lock, because pending money depends on them.

## Consequences

- A rename can answer 503 while a slow registration uses the category. Nothing is written, and the same request can be
  repeated.
- Uniqueness ignores case but not accents or inner spaces: `Café` and `Cafe` are different names.
- Accented letters are sorted by the collation of the database, so their position could change on another server.
- History returns `categoryId`, so a client needs the list, with inactive categories, to show names.
- OpenAPI, which ADR 0004 left for this module to reconsider, is still deferred: there is no client yet.
