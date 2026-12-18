# Data model

Everything the service stores, column by column, and what it works out instead of storing.
The picture and the short version are in the [README](../README.md#data-model). Why it is
shaped this way, with the cost of each choice, is in
[architecture.md](architecture.md#trade-offs).

The schema is defined in one place:
[V1__schema.sql](../src/main/resources/db/migration/V1__schema.sql), with the expiry
offerings in
[V2__expiry_offerings.sql](../src/main/resources/db/migration/V2__expiry_offerings.sql).
This page was compared with the database of the running stack, not only with those files:
[verification.md](verification.md).

## At a glance

Eleven tables, in one PostgreSQL schema named `loyalty`.

| Kind | Tables | After a row is written |
|---|---|---|
| Who | `customer` | Only its change counter moves |
| What happened | `purchase`, `redemption`, `refund` | Never changes |
| Points held | `point_grant` | Only `remaining_points` changes, and only downwards |
| Where points went | `redemption_allocation`, `refund_allocation`, `debt_entry` | Never changes |
| The journal | `ledger_entry` | Never changes |
| What a program offers | `reward`, `expiry_policy` | Changed only by the migration job |

Nothing is ever deleted. The service's database role could not if it tried:
[who may write what](#who-may-write-what).

A customer here is an id and nothing else. The model holds no name, address, contact
detail or payment detail. What the ids and the purchase history still mean for data
protection is in [security.md](security.md#release-blockers-before-any-exposure-beyond-localhost).

## Conventions

- **Two kinds of id.** An id that comes from the caller is text: `customer_id`,
  `purchase_id`, `refund_id`, a reward's `code`, a redemption's `idempotency_key`. The
  first four are held to a pattern by the database as well as by the service. An `id`
  column is a number the database generates.
- **References.** One table refers to a row of another by that generated number, except
  that a customer is referred to by `customer_id`, a reward by `code` and an expiry
  offering by `code`. The referring column is named `..._ref` in most places and `..._id`
  in three: `redemption_allocation.redemption_id`, and `grant_id` in both allocation
  tables. They mean the same.
- **Money** is a whole number of the currency's minor units (cents), in `amount_minor`.
  Over the API an amount is a decimal in major units.
- **Points** are whole numbers.
- **Times** are `timestamptz`, taken from the server's clock unless a column says
  otherwise.
- **Every column is required** unless its rules say *Optional*.
- **No reference deletes or updates anything it points at.** No foreign key has an
  `ON DELETE` or `ON UPDATE` action.

## Tables

### `customer`

One row per customer. It is created by the customer's first purchase.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `customer_id` | `text` | Primary key. 1 to 64 letters, digits, `.`, `_` or `-` | The calling system's id for the customer. The service gives it no meaning |
| `version` | `bigint` | Starts at 0 | Incremented by every request that may change the customer's points. The number means nothing; making the update takes the row lock, so changes to one customer happen one at a time |
| `created_at` | `timestamptz` | | When the row was created |

### `purchase`

One row per purchase. The record of what was bought and what it earned.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `id` | `bigint` | Primary key. Generated | The number other tables refer to |
| `purchase_id` | `text` | Unique. 1 to 100 letters, digits, `.`, `_`, `:` or `-` | The caller's id for the purchase, unique across all customers. Sent twice, it earns once |
| `customer_id` | `text` | Refers to `customer` | Whose purchase it is |
| `amount_minor` | `bigint` | Above 0 | The amount paid, in minor units |
| `currency` | `char(3)` | | ISO 4217 code. A deployment has one currency |
| `occurred_at` | `timestamptz` | Optional | When the caller says the purchase happened. For audit only: nothing is computed from it |
| `recorded_at` | `timestamptz` | | When the service recorded it. Expiry and the tier period are counted from this |
| `points_earned` | `bigint` | 0 or above | Points earned when it was recorded. A refund does not change this; it is subtracted when read |
| `earn_rule` | `text` | | Which earning rule produced the points, for an auditor: for example `FLOOR_PER_PURCHASE/1-per-USD/v1` |

Why: whole minor units avoid rounding error. A purchase below one currency unit is
recorded and earns nothing.

### `point_grant`

The points one purchase earned, with their own expiry. A purchase that earned nothing has
no grant; no purchase has two.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `id` | `bigint` | Primary key. Generated | The grant's number. The API shows it as `grantId` |
| `customer_id` | `text` | Refers to `customer` | Whose points they are |
| `purchase_ref` | `bigint` | Unique. Refers to `purchase` | The purchase that earned them |
| `points` | `bigint` | Above 0 | Points granted |
| `remaining_points` | `bigint` | From 0 to `points` | Points not yet redeemed, taken back by a refund, or used to pay debt. The one column that changes |
| `earned_at` | `timestamptz` | | When they were earned: the purchase's `recorded_at` |
| `expires_at` | `timestamptz` | After `earned_at` | The points are usable strictly before this instant |
| `policy_code` | `text` | Refers to `expiry_policy` | The expiry offering in force when they were earned |
| `policy_version` | `integer` | | That offering's version at the time |
| `policy_zone` | `text` | | The time zone the expiry was counted in, for example `UTC` |
| `month_end_rule` | `text` | `CLAMP` or `ROLL_FORWARD` | What was done about a date that does not exist a year on, such as 29 February |

Why: grants are what make expiry, and "closest to expiry first", possible. The four policy
columns are a snapshot: they record what the customer was promised when the points were
earned, whatever the program says now.

### `reward`

The program's catalog. Its rows come from the program file, applied by the migration job.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `code` | `text` | Primary key. 1 to 64 lower-case letters, digits or `-` | What a redemption names |
| `name` | `text` | | What a customer is shown |
| `cost_points` | `bigint` | Above 0 | Points it costs |
| `active` | `boolean` | Starts true | Whether it can be redeemed now |

Why: a reward dropped from the program file is made inactive and kept, because past
redemptions refer to it.

### `redemption`

One row per reward a customer took.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `id` | `bigint` | Primary key. Generated | The redemption's number. The API shows it as `redemptionId` |
| `customer_id` | `text` | Refers to `customer`. Unique together with `idempotency_key` | Who redeemed |
| `reward_code` | `text` | Refers to `reward` | What they took |
| `points_spent` | `bigint` | Above 0 | The reward's cost at that moment. A later change to the catalog does not reach it |
| `idempotency_key` | `text` | Unique together with `customer_id` | The caller's `Idempotency-Key` header. Sent twice by one customer, it redeems once |
| `created_at` | `timestamptz` | | When it was recorded |

### `redemption_allocation`

Which grants a redemption drew its points from. One row per redemption and grant.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `redemption_id` | `bigint` | Primary key, with `grant_id`. Refers to `redemption` | The redemption |
| `grant_id` | `bigint` | Primary key, with `redemption_id`. Refers to `point_grant` | The grant drawn from |
| `points` | `bigint` | Above 0 | How many points came from it |

Why: with these rows every balance can be explained grant by grant.

### `refund`

One row per refund of a purchase, or of part of one.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `id` | `bigint` | Primary key. Generated | The number other tables refer to |
| `refund_id` | `text` | Unique. 1 to 100 letters, digits, `.`, `_`, `:` or `-` | The caller's id for the refund, unique across all customers. Sent twice, it refunds once |
| `customer_id` | `text` | Refers to `customer` | Whose refund it is |
| `purchase_ref` | `bigint` | Refers to `purchase` | The purchase refunded. A purchase can have any number of refunds |
| `amount_minor` | `bigint` | Above 0 | The amount given back, in minor units |
| `points_reversed` | `bigint` | 0 or above. The sum of the four columns below | Points the purchase stopped being worth |
| `points_from_purchase` | `bigint` | 0 or above | Taken from the purchase's own grant, unspent and unexpired |
| `points_expired` | `bigint` | 0 or above | The purchase's own points that had already expired unused. Nothing is owed for them |
| `points_from_other` | `bigint` | 0 or above | Taken from the customer's other grants |
| `points_to_debt` | `bigint` | 0 or above | Could not be found, and are now owed |
| `created_at` | `timestamptz` | | When it was recorded |

Why: the breakdown is stored, so the answer to "why does this customer owe points" is a
row and not a reconstruction. A refund too small to change what the purchase earns has
`points_reversed` 0.

### `refund_allocation`

Which grants a refund took points from. One row per refund and grant.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `refund_ref` | `bigint` | Primary key, with `grant_id`. Refers to `refund` | The refund |
| `grant_id` | `bigint` | Primary key, with `refund_ref`. Refers to `point_grant` | The grant taken from |
| `points` | `bigint` | Above 0 | How many points were taken from it |

### `debt_entry`

What a customer owes, as a list of changes. A row is either points owed because of a
refund, or points paid off from a grant; the database refuses a row that is both or neither.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `id` | `bigint` | Primary key. Generated | The entry's number |
| `customer_id` | `text` | Refers to `customer` | Who owes |
| `points` | `bigint` | Not 0 | Above 0: now owed. Below 0: paid off |
| `refund_ref` | `bigint` | Optional. Refers to `refund`. Set when `points` is above 0, and only then | The refund that created the debt |
| `grant_ref` | `bigint` | Optional. Refers to `point_grant`. Set when `points` is below 0, and only then | The grant whose points paid some of it off |
| `created_at` | `timestamptz` | | When it was recorded |

Why: a customer who owes points has nothing available and a debt on record, never a grant
below zero. Nothing is updated, so how a debt arose and how it was repaid stay on record.

### `ledger_entry`

The journal: one signed line for every change to a customer's points.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `id` | `bigint` | Primary key. Generated | The entry's number, and the order of the journal |
| `customer_id` | `text` | Refers to `customer` | Whose points changed |
| `entry_type` | `text` | `EARN`, `REDEEM`, `REFUND`, `EXPIRE` or `ADJUST` | What kind of change. The last two are reserved: nothing writes them |
| `points` | `bigint` | Not 0. Above 0 for `EARN`, below 0 for `REDEEM` and `REFUND` | By how much |
| `purchase_ref` | `bigint` | Optional. Refers to `purchase`. Required for `EARN` and `REFUND` | The purchase that earned the points, or the one refunded |
| `redemption_ref` | `bigint` | Optional. Refers to `redemption`. Required for `REDEEM` | The redemption |
| `refund_ref` | `bigint` | Optional. Refers to `refund`. Required for `REFUND` | The refund |
| `created_at` | `timestamptz` | | When it was recorded |

Why: it is a transaction log, written beside every change. Nothing is worked out from it:
balances come from the grants ([the trade-off](architecture.md#trade-offs)). Each line
repeats what a purchase, a redemption or a refund already records, so the journal could be
rebuilt from those three tables, and the tests check that it matches them.

- From the journal alone: points held less points owed, and the totals earned, spent and
  reversed.
- Not from the journal alone: available points. Expiry belongs to a grant, and the journal
  does not say which points have expired.

A refund's line carries everything it reversed, the part that became debt included, so a
customer's journal adds up to points held less points owed. Paying off a debt lowers
points held and points owed by the same amount, so that total does not move and the
journal has no line for it.

### `expiry_policy`

The ways of counting expiry a program can choose from. The program file names one.

| Column | Type | Rules | What it is |
|---|---|---|---|
| `code` | `text` | Primary key | What the program file names, and what each grant records |
| `version` | `integer` | Above 0 | The offering's version, copied onto each grant |
| `period_unit` | `text` | `MONTHS` or `DAYS` | What the period is counted in |
| `period_amount` | `integer` | Above 0 | How many of them |
| `boundary` | `text` | `INSTANT` or `END_OF_DAY` | Whether points last to the same time of day, or through the end of that day |
| `active` | `boolean` | Starts true | Whether a program may choose it. The service refuses to start on one that is not |
| `description` | `text` | | The offering in words |

Three rows are supplied:

| `code` | Points last |
|---|---|
| `CALENDAR_12M_END_OF_DAY` | Through the end of the calendar day 12 months after earning |
| `CALENDAR_12M_INSTANT` | 12 calendar months, to the same time of day |
| `DAYS_365` | Exactly 365 days |

Why: they are ways of counting time, not any one company's data. Adding one is a row, not
a release.

### `flyway_schema_history`

Not part of the model: the migration tool's own record of which migrations ran. It is in
the same schema, and the service's role has no access to it.

## Indexes

Every primary key and every *Unique* rule above has an index. Besides those:

| Index | On | Finds |
|---|---|---|
| `purchase_customer_idx` | `purchase (customer_id, recorded_at)` | A customer's purchases in a period: the tier |
| `point_grant_open_idx` | `point_grant (customer_id, expires_at)`, only rows with `remaining_points` above 0 | What a customer can spend, closest to expiry first: every balance, redemption and refund |
| `point_grant_customer_idx` | `point_grant (customer_id, id)` | A customer's grants, spent and expired ones included |
| `redemption_allocation_grant_idx` | `redemption_allocation (grant_id)` | What redemptions took from a grant |
| `refund_purchase_idx` | `refund (purchase_ref)` | The refunds of a purchase: how much of it is left to refund |
| `refund_customer_idx` | `refund (customer_id)` | A customer's refunds |
| `refund_allocation_grant_idx` | `refund_allocation (grant_id)` | What refunds took from a grant |
| `debt_entry_customer_idx` | `debt_entry (customer_id)` | What a customer owes |
| `debt_entry_grant_idx` | `debt_entry (grant_ref)`, only rows that have one | What debt took from a grant |
| `ledger_entry_customer_idx` | `ledger_entry (customer_id, id)` | A customer's journal, in order |

## Worked out, not stored

No table holds a balance, a debt total or a tier. Each is computed when it is read, and
again inside every operation that depends on it, so none of them can be stale and none
needs a scheduled job.

| Value | How it is worked out |
|---|---|
| Available points | The sum of `remaining_points` over the customer's grants that have not expired |
| Whether a grant has expired | The time now is at or after its `expires_at`. Where the program sets `policy-change-mode: RETROACTIVE`, the expiry is recounted from `earned_at` under the program's current offering instead |
| Points owed | The sum of `points` over the customer's `debt_entry` rows |
| Tier | The `points_earned` of the customer's purchases recorded in the last `window-months`, less the `points_reversed` of refunds of those purchases, set against the program's levels |
| What is left to refund of a purchase | Its `amount_minor` less the `amount_minor` of its refunds |

Not in the database at all: the program. Its name, currency, earning rate, choice of
expiry offering and tiers are read from the program file when the service starts
([configuration.md](configuration.md)). Only the rewards are copied into a table, because
redemptions refer to them.

## What always holds

Held by the database, whatever the service does:

- A purchase id or a refund id is recorded once, and an `Idempotency-Key` once per customer.
- A purchase has at most one grant.
- A grant holds between nothing and what was granted. It cannot go below zero.
- A grant expires after it was earned.
- A refund's four parts add up to what it reversed.
- A debt entry is either owed for a refund or paid from a grant.
- A journal line of each kind has the right sign and names what caused it.
- Amounts, costs and allocations are above zero.
- Every reference points at a row that exists.

Held by the service, in one transaction under the customer's lock. The database has no
rule for these; the tests check them against the stored rows after sequences of purchases,
redemptions, refunds and repayments, and for every sample customer
([Books.java](../src/test/java/com/loyaltypoints/support/Books.java)):

- A grant's `points` equal its `remaining_points`, plus what redemptions took from it, plus
  what refunds took from it, plus what went from it to debt.
- A redemption's `points_spent` equal the sum of its allocations.
- A refund's `points_from_purchase`, `points_expired` and `points_from_other` together
  equal the sum of its allocations.
- A customer's journal adds up to the `remaining_points` of all their grants, expired ones
  included, less what they owe.
- A customer's journal has exactly one line for each purchase that earned points, each
  redemption, and each refund that reversed points, with the same points and the same time.

Also held by the service, with no database rule: refunds of a purchase never exceed its
amount, and no more of a debt is paid off than is owed.

## What each operation writes

Each is one transaction. A request that is refused writes nothing. A request repeated
with the same id writes step 1 only, and is answered with the first result.

**A purchase**

1. `customer`: a row if the customer is new; `version` plus one.
2. `purchase`: one row.
3. If it earned points: one `point_grant`, and one `ledger_entry`, `EARN`.
4. If the customer owes points: `remaining_points` reduced on the grants closest to expiry,
   and one `debt_entry` below zero for each.

**A redemption**

1. `customer`: `version` plus one.
2. If the customer owes points, the debt is paid first, as in step 4 above.
3. One `redemption`. For each grant drawn from, closest to expiry first:
   `remaining_points` reduced and one `redemption_allocation`. One `ledger_entry`, `REDEEM`.

**A refund**

1. `customer`: `version` plus one.
2. If the customer owes points, the debt is paid first.
3. One `refund`. For each grant taken from, the purchase's own first and then the others
   closest to expiry first: `remaining_points` reduced and one `refund_allocation`. One
   `ledger_entry`, `REFUND`, if any points were reversed. One `debt_entry` above zero if
   some could not be found.

Reading writes nothing. The migration job writes the schema, `expiry_policy` and `reward`.

## Who may write what

Two database roles. `loyalty_owner` owns every table and is used only by the one-shot
migration job. `loyalty_app` is the running service, and the sample-data job:

| Table | `loyalty_app` may |
|---|---|
| `customer` | Read, insert, update `version` |
| `purchase` | Read, insert |
| `point_grant` | Read, insert, update `remaining_points` |
| `redemption` | Read, insert |
| `redemption_allocation` | Read, insert |
| `refund` | Read, insert |
| `refund_allocation` | Read, insert |
| `debt_entry` | Read, insert |
| `ledger_entry` | Read, insert |
| `reward` | Read |
| `expiry_policy` | Read |

It cannot delete or truncate anything, change the schema, or rewrite a purchase, a refund,
a journal line or a debt entry. The other controls around the database are in
[security.md](security.md).

## Reading it through the API

Each table can be read, one customer at a time:

| Table | Read it with |
|---|---|
| `customer` | `GET /api/v1/customers` (only where the deployment switches it on) |
| `purchase` | `GET .../{customerId}/purchases` |
| `point_grant` | `GET .../{customerId}/grants`, with what redemptions, refunds and debt took from each grant |
| `redemption`, `redemption_allocation` | `GET .../{customerId}/redemptions` |
| `refund`, `refund_allocation` | `GET .../{customerId}/refunds` |
| `debt_entry` | `GET .../{customerId}/debt` |
| `ledger_entry` | `GET .../{customerId}/activity`, each entry with the purchase, reward or refund behind it |
| `reward` | `GET /api/v1/rewards` (active rewards only) |
| `expiry_policy` | Not listed. The policy applied is on every grant |

What is worked out is read with `GET .../{customerId}/balance` (available points and
points owed), `GET .../{customerId}/tier`, and `GET /api/v1/program` (the program). The answers are described in
[openapi.yaml](openapi.yaml), and tried in [demo.md](demo.md).

## Changing the schema

A change is a new file beside the two above. The migration job applies it as
`loyalty_owner` before the service starts; the service never migrates and does not hold
that role's password ([deployment.md](deployment.md)). The two files there now are a
single baseline: nothing had been deployed that needed preserving, so earlier migrations
were merged into them.
