# ADR 0001: Transaction lifecycle, idempotency and financial integrity

- **Status:** accepted
- **Date:** 2026-12-24

## Context

Balances and outstanding bill amounts are derived from `CONFIRMED` transactions; they are never stored. Every
status change is therefore a balance change and needs the same protection as a new transaction.

## Decisions

### 1. Status-based lifecycle with audit metadata

`PENDING → CONFIRMED`, `PENDING → CANCELLED`, `CONFIRMED → REVERSED`. `CANCELLED` and `REVERSED` are terminal.

- Each transition records its timestamp. Cancellation and reversal also require a reason.
- **A reversal is a correction**: the record was wrong. It leaves every balance, including past ones, as if the
  transaction had not been confirmed. **A refund is a new event**: money really moved back on another date, so it is
  registered as a new `INCOME` and the original stays `CONFIRMED`.
- Reversing a bill payment restores the bill's outstanding amount. The `bill_payments` row is kept as history.
- *Rejected:* compensating entries. They keep closed periods fixed, but every total, history and bill query would have
  to recognise them, and they would mix corrections with real events.

**Repeated transitions.** Requesting the state a transaction is already in is a no-op that returns the current version
and keeps the original timestamp. For cancel and reverse this requires the same reason; a different reason is rejected
rather than silently discarded. Any other transition out of a terminal state is rejected.

### 2. Idempotency key and fingerprint on `transactions`

`(user_id, idempotency_key)` is unique, and `request_fingerprint` holds a SHA-256 of a versioned canonical form of the
operation and its normalised arguments.

- Same key and fingerprint: return the original result, whatever its current status. Same key, different fingerprint:
  `IdempotencyConflictException`.
- The key is checked **before** account status, funds or outstanding amount, so later changes cannot fail a retry.
- A transaction-scoped advisory lock on (user, key) is taken before any row lock. It serialises requests that share a
  key but use different accounts, which account locks cannot do.
- The key is stored in the same row as the money movement, so they commit or roll back together. A failed operation
  does not consume its key.
- The unique constraint is the backstop for writers that bypass the service. PostgreSQL aborts the transaction on a
  violation, so the operation is rerun in a new transaction and then finds the original.
- *Rejected:* a separate key table (needs cleanup and in-progress states) and Redis (cannot commit atomically).

### 3. Overdraft is a spending policy, not an invariant

`CASH`, `WALLET` and `BANK` cannot be overdrawn by **new spending**: confirmed expenses, outgoing transfers, bill
payments, and confirmation of pending ones. `CREDIT_CARD` may go negative.

- The amount must fit the **lowest end-of-day balance from the transaction date onward**. Backdated spending is
  therefore checked against everything already recorded after it, and future-dated spending may use income confirmed
  up to that date. `transaction_date` has no time, so movements within one day are netted.
- Pending transactions reserve nothing; funds are checked on confirmation.
- Reversals, cancellations and income are never blocked by the balance. A balance **can** therefore be negative after a
  correction, and further spending is refused until it is covered.

### 4. PostgreSQL guards rows, services guard aggregates

| Rule | Enforced by |
|---|---|
| Status values, timestamps and reasons per status, key/fingerprint pairing, key uniqueness, ownership, currency | PostgreSQL |
| Allowed transitions | Entity, under a row lock |
| Overpayment, spending policy, active accounts | Service, under account and bill locks |

A `CHECK` cannot see other rows or the previous state, and triggers would duplicate the Java rules and still need the
same locks.

`updatable = false` stops Hibernate from writing financial columns after insert. It is **not** database immutability:
bulk JPQL, native SQL and `psql` can still change them. Real immutability would need column-level `UPDATE` privileges
for a separate application role, which is a deployment decision left open.

**Legacy rows.** V5 marks rows already `CONFIRMED` or `REVERSED` with `legacy_audit = TRUE` and leaves their unknown
timestamps `NULL`. The constraint accepts missing audit data only on those rows. No timestamps are invented.

### 5. Locking and retries

Order for every balance-affecting operation: **idempotency key → accounts by ascending UUID → bill → transaction**.

Lifecycle operations use *discover, lock, verify*: read the identifiers without locks, lock in the global order, then
check that the identifiers still match before changing anything.

- `lock_timeout` bounds each wait (`flowkoin.financial.lock-timeout`). A timeout is returned to the caller, not
  retried, because retrying would only multiply the wait.
- Deadlocks, serialization failures and idempotency-key violations are retried up to 3 times with jitter. All three mean
  PostgreSQL rolled the transaction back, so a rerun cannot duplicate it.
- There is no retry when the operation joined a caller's transaction: that transaction is already aborted, and only its
  owner can restart it.

## Consequences

- Operations on one account are serialised, which is acceptable for personal finance but not for a hot shared account.
- Users may have to record older income before the spending it covered.
- Any new balance-affecting write must go through these services; SQL that bypasses them skips the aggregate rules.
