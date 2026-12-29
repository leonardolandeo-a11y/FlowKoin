# ADR 0008: Bill and payment API

- **Status:** accepted
- **Date:** 2026-12-29

## Context

Bills were the last financial module without endpoints. Their services already register payments atomically, under the
locks of [ADR 0001](0001-transaction-lifecycle-and-integrity.md). This record covers how they are exposed, following
ADR [0004](0004-rest-api-conventions.md), [0006](0006-transaction-api.md) and [0007](0007-openapi.md). The locking
order, the retries and the stored fingerprints do not change.

## Decisions

### 1. Resources

| Method and path | Request | Success |
|---|---|---|
| `POST /api/bills` | `name`, `description`\*, `totalAmount`, `currency`, `dueDate`\* | 201 |
| `GET /api/bills` | `?page=0&size=20` | 200, page |
| `GET /api/bills/overdue` | `?page=0&size=20` | 200, page |
| `GET /api/bills/{billId}` | | 200 |
| `GET /api/bills/{billId}/amounts` | | 200 |
| `PUT /api/bills/{billId}` | `name`, `description`, `dueDate`, `version` | 200 |
| `PUT /api/bills/{billId}/total-amount` | `totalAmount`, `version` | 200 |
| `POST /api/bills/{billId}/cancel` | `reason`, `version` | 200 |
| `POST /api/bills/{billId}/payments` | `accountId`, `amount`, `paymentDate`, header `Idempotency-Key` | 201 or 200 |
| `GET /api/bills/{billId}/payments` | `?page=0&size=20` | 200, page |
| `GET /api/bills/{billId}/payments/{paymentId}` | | 200 |

\* Optional.

- The total has its own endpoint because it depends on the payments, needs the bill lock and fails in other ways.
- When updating, `description` and `dueDate` must be sent, even as `null`, so that forgetting one does not clear it.

### 2. Two amounts, read together

- **Outstanding** is what is owed today. Confirmed payments dated later do not count yet.
- **Payable** is the most that can still be paid. Every confirmed payment counts, whatever its date. This is the limit
  that registering a payment applies.

With a total of 100 and a payment of 60 dated tomorrow, 100 is outstanding and 40 is payable. A bill can therefore be
overdue with nothing left to pay. Both are zero once it is cancelled, and a reversal restores them.

`/amounts` reads both in one `REPEATABLE_READ` snapshot, for one day of the configured `Clock`. *Rejected:* adding
them to every bill. Payments do not change the version of a bill, so two different answers would carry the same
version.

### 3. Payments

- A payment is `{id, billId, transaction}`. The payment and its transaction are two resources with two identifiers:
  `Location` points to the payment, and `transaction.id` is the one to reverse, through the endpoint of ADR 0006.
  *Rejected:* a second way to reverse.
- **A payment is a financial record, not an order to a bank.** One dated in the future is confirmed at once: it
  already reduces the payable amount, and the funds of the account from that date onward. Nothing runs when the date
  arrives, and nobody moves the money. The OpenAPI description says so.
- To pay in full, the client sends the payable amount. *Rejected:* a flag to pay everything, whose amount could change
  between a request and its retry.
- The key follows ADR 0006 and is shared with incomes, expenses and transfers. A replay returns the payment as it is
  now, even if it was reversed or the bill was cancelled since.
- A payment is found only through its own bill. Under another bill it is a 404, even if the user owns both.

### 4. Changes and concurrency

Registering a payment, changing the total and cancelling take the bill lock, so each one sees the result of the
previous one. Changing the details is only an optimistic edit, now with the same limit for lock waits. The three edits
require `version`. Requesting the current total, or cancelling again with the same reason, is still a no-op.

### 5. Errors

| Status and type | Meaning |
|---|---|
| 409 `bill-overpayment` | The payment exceeds the payable amount |
| 409 `total-below-paid` | The new total is less than the confirmed payments |
| 409 `confirmed-payments` | Cancelling a bill that has confirmed payments: reverse them first |
| 409 `cancelled-bill` | The bill is cancelled, or was cancelled with another reason |
| 400 | The account and the bill have different currencies |

The rest are those of ADR 0006. No detail repeats an amount.

### 6. Loading

The history, a single payment and a replay load the payment together with its transaction, so the number of queries
does not depend on the number of payments, and nothing is loaded after the transaction ends. All lists are read in one
snapshot.

## Consequences

- **Retrying `POST /api/bills` can create a duplicate.** As with accounts, names are not unique and there is no key,
  since creating a bill moves no money. After a lost response, the client must list the bills before trying again. A
  duplicate can be cancelled but not deleted, and until then it can be paid by mistake. Accept a key here too if that
  happens.
- Showing the amounts of a list needs one request per bill.
- Bills can only be filtered by being overdue.
- A payment gets no category when it is registered. It can be set afterwards, like that of any expense.