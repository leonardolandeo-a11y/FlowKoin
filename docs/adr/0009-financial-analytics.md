# ADR 0009: Financial analytics

- **Status:** accepted
- **Date:** 2026-12-29

## Context

Balances, income, expenses and bills could only be read one resource at a time. The analytics API adds them up. It
follows [ADR 0001](0001-transaction-lifecycle-and-integrity.md) for what counts,
[ADR 0004](0004-rest-api-conventions.md) for the format and [ADR 0008](0008-bill-api.md) for bill amounts. It only
reads: no write path, lock, constraint or migration changed.

## Decisions

### 1. Resources

| Method and path | Parameters |
|---|---|
| `GET /api/analytics/dashboard` | |
| `GET /api/analytics/balances` | `date`\*, today by default and never in the future |
| `GET /api/analytics/cash-flow` | `startDate`, `endDate` |
| `GET /api/analytics/categories` | `startDate`, `endDate` |
| `GET /api/analytics/trends` | `startDate`, `endDate`, `interval` (`DAY` or `MONTH`) |
| `GET /api/analytics/bills` | |

\* Optional.

- `startDate` is inclusive and `endDate` exclusive. The dashboard covers today and the month to date.
- Every row has a `currency`, and different currencies are never added. *Rejected:* converting them, because there is
  no source of exchange rates, and a total would change with the rate chosen.
- A currency without data is left out, so a new user gets an empty list. The dashboard shows every currency that has
  an account, a movement or a bill, with zeros for the rest.
- *Rejected:* percentages. They need rounding, and clients can calculate them.

### 2. What counts

| Total | Definition |
|---|---|
| Income, expenses | `CONFIRMED` transactions of that type, dated in the period and not after today |
| Balance | Opening balances plus every confirmed movement up to the date, as for one account |
| Outstanding, payable | As in ADR 0008, added over the bills that are not cancelled |
| Overdue | The outstanding part of the bills due before today |

- Transfers are neither income nor expenses. Both accounts have the same currency, so they cancel out in the balance.
- A bill payment is counted once, as the expense that it already is.
- An opening balance is not income.
- Movements dated in the future wait for their date. `asOfDate` tells the client which day was the last one counted.
- Balances separate active and inactive accounts. A duplicate account can only be deactivated, and its opening balance
  would silently inflate a single total. Cash flow includes both, because deactivating an account does not undo what
  was spent.

For each currency and date, therefore:

    closing balance = opening balances + income − expenses, from the beginning up to that date

A test checks this, on a random but repeatable history, against the balances that the account service calculates.

### 3. Results are recalculated, not kept

**A past period is not an immutable snapshot.** Each request uses the records as they are now:

- Reversing a transaction removes it from the month in which it was dated.
- A renamed category appears with its new name in every period.
- An account counts as active or inactive by its current state, also for past dates.
- An opening balance has no date. It applies to every date, even before the account was created.

This is how account balances already work. *Rejected:* storing monthly closings. They would have to be corrected or
contradict the account whenever an old record is reversed.

Bills have no date parameter for the same reason: earlier totals and cancellations are not recorded, so an answer about
the past would be wrong.

### 4. Trends

- A point is a day or a calendar month. The first and last month are cut to the period, and `startDate` and `endDate`
  of each point say what it covers.
- No point starts after today. The one that contains today keeps its end but counts only up to today.
- A day or month without movements is a point with zeros, and every currency has the same points.
- A currency without movements in the period is left out. A period entirely in the future has no items.
- At most 366 days or 120 months, measured on the period requested, so the answer does not depend on today.

The points always add up to the cash flow of the same period. Java fills the gaps, over a list that is bounded by the
limits. *Rejected:* `generate_series` joined with the currencies, a longer query for the same result.

### 5. Queries and snapshot

- PostgreSQL adds everything. Each endpoint runs one statement, which always sees a single snapshot, plus the check of
  the session that every request makes.
- The dashboard reuses three of those statements in one read-only `REPEATABLE_READ` transaction. In `READ_COMMITTED`,
  a payment between two of them could have left the account and still be owed. *Rejected:* one large statement, which
  would repeat the definitions to save two round trips.
- Reads take no row locks: they neither wait for a payment nor delay it.
- `AnalyticsRepository` is not a `JpaRepository`, so it offers no method that writes.
- `findConfirmedTotalsByType` was not reused because it takes one currency at a time.

### 6. Precision

An amount has at most 15 integer digits, but a total can have more. `SUM` over `NUMERIC(19,4)` has no such limit, and
Java adds and subtracts `BigDecimal` exactly. The limits of a transaction are not applied to totals, and nothing is
rounded.

### 7. Order

By currency, then: categories by type (`EXPENSE` first), largest amount and category ID, with uncategorized last among
equals; points by date.

### 8. No new index

Measured on PostgreSQL 17 with 300,000 transactions, for a user with 200 of them and for one with 100,000:

| Query | 200 | 100,000 |
|---|---|---|
| Balances | 0.4 ms | 57 ms |
| Cash flow, one month | 0.01 ms | 0.2 ms |
| Cash flow, five years | 0.2 ms | 46 ms |
| Categories, one year | 0.05 ms | 8 ms |
| Trend, 365 days | 0.06 ms | 7 ms |
| Trend, five years by month | 0.2 ms | 63 ms |
| Bills, 10 and 3,000 of them | 0.1 ms | 36 ms |

A covering index halved the five-year queries, but takes 28 MB and slows down every write. *Rejected* for now, like a
cache or a materialized view, which would also need to be refreshed after each reversal.

## Consequences

- Balances and long periods cost more as the history grows, since they add it from the beginning.
- A refund is an `INCOME` (ADR 0001), so it raises income instead of lowering expenses. The net is right.
- Bill payments have no category until one is set, and appear as uncategorized.
- Two requests can see different data. Only the dashboard shows several totals from the same moment.
- The definitions of balance, outstanding and overdue exist both per resource and per currency. Tests compare them;
  change both together.
