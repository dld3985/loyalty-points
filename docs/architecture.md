# Architecture

How the service is put together, and why. The short version is in the
[README](../README.md#how-it-is-built); the directories are mapped in
[development.md](development.md#repository-layout).

## Data model

| Table | Holds | Why it is shaped this way |
|---|---|---|
| `customer` | Opaque id, a `version` counter | Updating `version` takes the row lock that serialises all point changes for one customer |
| `purchase` | Caller's purchase id (unique), amount in integer minor units, currency, server record time, points earned, rule id | Integer money avoids rounding error. The rule id lets an auditor see which rounding rule produced the points. The unique id makes a retried purchase harmless |
| `point_grant` | One grant of points per earning purchase: points, `remaining_points`, earn instant, expiry instant, and a snapshot of the policy, zone and month-end rule | Grants are what make expiry and "closest to expiry first" possible. The snapshot records what the customer was promised at the time |
| `redemption` | Reward, points spent, idempotency key (unique per customer) | The key makes a retried redemption harmless |
| `redemption_allocation` | Which grants each redemption drew from, and how much | Every balance can be explained grant by grant |
| `refund` | Caller's refund id (unique), the purchase, the amount, the points reversed and where they were found | The id makes a retried refund harmless. The four-way breakdown is stored, so the answer to "why does this customer owe points" is a row, not a reconstruction |
| `refund_allocation` | Which grants each refund took points from, and how much | Same reason as for redemptions |
| `debt_entry` | Append-only: `+n` owed after a refund, `-n` paid off by a later grant | What is owed is the sum. Nothing is updated, so how a debt arose and was repaid stays on record |
| `ledger_entry` | Append-only signed journal: `EARN +n`, `REDEEM -n`, `REFUND -n` | The audit trail. Its total for a customer is points held less points owed |
| `expiry_policy` | The expiry offerings, as data | A deployment picks its default by configuration; adding an offering is a row, not a release |
| `reward` | Catalog: code, name, cost, active | The program's own, applied from its configuration by the migration job. Only that job can write it; a dropped reward is kept, inactive, for the redemptions that name it |

Each table can be read through the API, one customer at a time:

| Table | Read it with |
|---|---|
| `customer` | `GET /api/v1/customers` (only where the deployment switches it on) |
| `purchase` | `GET .../{customerId}/purchases` |
| `point_grant` | `GET .../{customerId}/grants`, with what redemptions, refunds and debt took from each grant |
| `redemption`, `redemption_allocation` | `GET .../{customerId}/redemptions` |
| `refund`, `refund_allocation` | `GET .../{customerId}/refunds` |
| `debt_entry` | `GET .../{customerId}/debt` |
| `ledger_entry` | `GET .../{customerId}/ledger` as stored, `.../activity` with causes spelled out |
| `reward` | `GET /api/v1/rewards` (active rewards only) |
| `expiry_policy` | Not listed. The policy applied is on every grant |

Available points = sum of `remaining_points` over grants whose expiry has not passed. That is
computed when the balance is read and again inside every redemption, so it is right without
any background job. An expiry instant is exclusive: points are usable strictly before it.

A tier has no table. It is computed when read from the purchases of the last 12 months and
their refunds, so it too needs no job: it drops when a purchase leaves the window or is refunded.

A refund makes the purchase worth what its remaining amount would earn. The points it
reverses come from the purchase's own unspent points, then the customer's other points
closest to expiry first, and the remainder becomes debt. Points that had expired unused are
written off. Every later change to that customer's points settles debt first.

## Trade-offs

Each is a choice with a cost. The cost is stated so it can be disagreed with.

**Points and money**

- **Stored remaining balance per grant vs. deriving it from history.** Each grant keeps a mutable
  `remaining_points`. Reads are one indexed query; the cost is a second copy of the truth,
  held in line by constraints and by tests that compare it to the allocations and the ledger.
- **Expiry at read time vs. a scheduled job.** Nothing has to run on time for expiry to be
  correct. The cost: expired grants stay in the table to be skipped, and there is no "points
  expired" ledger event yet.
- **A lock per customer vs. optimistic retries.** One row lock makes overspending impossible
  and the code simple. All writes for one customer queue behind each other, which is fine
  for people and a bottleneck if one "customer" is really a busy shared account.
- **Expiry fixed when earned vs. computed from current policy.** Prospective by default: a
  promise made is kept, and history is auditable. A policy correction does not reach old
  points unless the deployment switches to retroactive mode.
- **End of day vs. the exact instant.** The default lets points be used through the end of
  the day, which is easier to explain to a customer, and runs up to 24 hours past a strict
  12 months. That exception was accepted explicitly; both strict offerings are available.
- **Debt as its own record vs. a negative balance.** A customer who owes points has zero
  available and a separate debt, never a negative grant. Grants keep the simple rule that they
  hold between nothing and what was granted; the cost is one more table and one more sum on
  every balance read.
- **Tier computed when read vs. stored.** A tier can never be stale and needs no job to
  demote anyone. The cost is a sum over a year of purchases on every tier read, and no
  record of when a customer's tier changed.

**Service and operations**

- **Hand-written SQL (Spring JDBC) vs. an ORM.** Locking and queries are visible and exactly
  what runs. The cost is mapping code and no generated schema.
- **Migrations as a separate job vs. at service startup.** The running service never holds
  schema-owner credentials. The cost is one more deployment step to order correctly.
- **One failure path vs. handling errors where they occur.** Every failure, wherever it is
  raised (the application, the framework, the servlet container before any application code
  runs), becomes a problem document and one log event in a single place. The cost is a
  custom container error page and filter that a framework upgrade could break; tests hold
  each entry point.
- **Readiness without the database vs. with it.** During a database outage the service stays
  in rotation and answers `503` with `Retry-After` itself. With one database behind every
  instance, the alternative takes them all out at once and hands callers the load balancer's
  error. The cost: the container reads "healthy" while every request fails, so the
  dependency has to be watched on `/actuator/health`.
- **A keyed reference in logs vs. the customer id.** A customer's activity can be followed
  and alerted on without logs holding personal data. The cost is one more required secret,
  and a key rotation breaks the link between earlier and later lines.
- **Views of one customer's records vs. views of whole tables.** Every table can be read,
  but through a customer: the history views sit behind the same access check as the balance
  and stay safe when authentication arrives. Nothing returns everyone's purchases or
  journal in one call. The cost: there is no cross-customer view for an operator; that is
  still a database query.
- **A customer list behind a setting vs. none, or always.** A demonstration cannot be
  browsed without it, and no customer-facing service should let a caller enumerate
  customers. So it exists, is off as shipped, and the local stack turns it on with a
  warning in the log. The cost is a route whose presence depends on configuration.
- **Pages by cursor vs. by page number.** A page is "the records before this one", so pages
  do not shift or repeat when something is recorded while they are being read. The cost:
  no jumping to page 7, and no total count.
- **An API model of its own vs. returning what the services return.** The answers over HTTP
  are separate types from the services' results, so the published contract and the inside
  of the service can change independently, and a test can hold the contract to its
  description without starting anything. The cost is a couple of dozen small records that today
  mirror the service results field for field, and a mapping to keep in step. JSON over HTTP
  is still all any caller sees, so a front end, a script and the browser's developer
  console are served alike.
- **Sample customers through the service's operations vs. inserted rows.** A job runs the
  real purchase, redemption and refund operations with its clock set back. The sample
  customers cannot break a rule, and need no upkeep when the schema changes. The cost: one
  more container on every start (about three seconds here), and a settable clock in the
  code, confined to that job's process.
- **The program as a file vs. as data managed through the API.** A company makes the
  service its own by editing one file; nothing has to be built to administer tiers or
  rewards, and the running service still cannot write its own catalog. The cost: a change
  to the program takes a restart, and there is no history of what the program used to be
  beyond what each purchase and grant recorded at the time. An administration API was
  considered and left out. It would take the program held in tables instead of the file,
  tier rules read on each request and not once at start, a database role allowed to
  write them, and authentication first, since such an API changes what every customer's
  points are worth.
- **Tiers by name in configuration vs. fixed in code.** Any number of tiers, called
  anything, including a tier every customer holds, or none. The cost: a tier name is free
  text in the API, not a closed list a client can switch on; clients read the list from
  the program operation.
- **One place that holds points vs. each operation doing it.** Purchases, redemptions and
  refunds decide what should happen; one component (`PointsAccount`) takes the lock, moves
  points between grants, writes the journal and settles debt. The three cannot disagree
  about how points are held. The cost is one more class between a service and its tables.
- **A flag and a TODO for each feature not built vs. a list in a document.** What is
  missing is named in the configuration and marked where it would go in the code, and
  cannot be switched on by mistake: the service refuses to start. The cost is flags that
  do nothing but refuse, each to be made real or removed as its feature is built.
- **Each process given only its own secrets vs. one set for all.** The migration job
  holds the schema owner's password and nothing else; the sample-data job the application
  role's; only the service, which answers requests, holds the key for the customer
  reference in logs. The cost is a startup check that has to know which process it is in.
- **Few dependencies vs. convenience.** Validation and the access-control seam are small
  hand-written code, and the OpenAPI file is maintained by hand. Less to patch; the cost is
  that parts of the API description can drift from the code (see [limitations.md](limitations.md)).

**Build, run and demonstrate**

- **The real database in tests vs. a mock of it.** Everything that touches the database is
  tested against PostgreSQL in a container, set up by the deployment's own role script and
  migration job. What keeps a customer from spending points twice is a row lock,
  constraints and a role's privileges: a mocked repository would pass with the lock
  removed, and hand-written SQL is only tested when PostgreSQL runs it. Mocks are used in
  one place, the unit tests of the services, where they stand in for the repositories so
  that what a service decides is tested in milliseconds and a failure names the layer.
  The cost: the tests that need the database need Docker and take most of the build's
  time, and the service unit tests are written against the repositories' methods and have
  to follow them when they change. A mock is the right tool for what is not ours to run,
  such as a payment provider; there is no such dependency yet.
- **Build inside Docker vs. on the host.** The start command needs nothing but Docker and
  gives the same Java 21 build on every machine. The cost: the first run downloads a JDK
  image and the libraries, and the image build does not run the tests.
- **One command per platform vs. one portable tool.** A short PowerShell script and a short
  POSIX shell script that do the same thing, rather than a Makefile or a task runner that
  would have to be installed first. The cost is two files to keep in step.
- **Format and style checks fail the build vs. warn.** Nobody has to remember or review
  layout, and the code cannot drift. The cost: a contributor's first build after an edit can
  fail until `spotless:apply` is run, and each build spends about 3.5 seconds on the checks.
- **A formatter with no options vs. a tuned style.** palantir-java-format was taken as it
  comes, with the 4-space, 120-column layout the code already had. Nothing to maintain; the
  cost is that its occasional odd wrapping is accepted rather than fixed.
- **One image under two tags vs. one tag.** The migration job and the service run the same
  build. Under one tag the two builds raced, the image id changed from run to run, and every
  start restarted a service that had not changed; the job now has a tag of its own. The cost
  is a second name for the same image.
- **Swagger UI through the proxy vs. inside the service.** The page is a separate container
  on the same origin as the API, so it can call the API without the API allowing
  cross-origin requests, and the service gains no dependency. The cost is one more container
  and a hand-written description to keep true.

## Why layered, and when not

The code is organised by layer, one set for the whole application, and not by feature
module. That was chosen for what this service is:

- **It is one business area.** Purchases, redemptions and refunds all change the same
  grants of points under the same customer lock. Split into modules, each would need the
  others' tables or a shared core that is most of the code, and the boundaries would be
  drawn through the middle of a transaction.
- **It is small.** Under a hundred source files. A reader finds the SQL in one package, the rules in
  another, the HTTP in a third.
- **The rules can be tested with nothing running**, because the domain layer depends on
  nothing; that is a property of the layering, enforced by the build.

Layers stop being the right choice when the service grows a second business area that
does not share those transactions: customer profiles, promotions, partner billing. Then
`service` and `repository` fill with classes that have nothing to do with each other, and
a change to one area starts touching files of another. That is the point to move to a
modular monolith: a module per area, each with its own layers and a small public surface,
over a shared platform for errors, logging and access. The signs to watch for:

| Sign | Means |
|---|---|
| A new feature needs no existing table and no existing lock | It is a second area, not more of this one |
| Two people regularly change the same package for unrelated reasons | The package is hiding two things |
| A part must be released, scaled or owned separately | It wants a boundary it can later be cut along |
| The access rules differ by area (customers here, staff there) | One seam for all routes is no longer enough |

What does not change with that choice is how a front end uses the service. Angular, React
or a mobile app sees HTTP and JSON described by [openapi.yaml](openapi.yaml), problem documents for
every failure, and (when added) a token checked at one seam. All of that is the same in
either structure.

## Layers

```
  HTTP  ->  api  ->  service  ->  repository  ->  PostgreSQL
            |          |              |
            |          +--------------+----->  domain   (the rules; nothing but the JDK)
            +-- api.model  (what goes over the wire)
            +-- api.http   (what surrounds every request)
```

- **`domain`** holds the rules: rounding, expiry arithmetic, redemption order, refunds,
  tiers, what a valid id is. No framework, no SQL, no HTTP. Its error codes are names; that
  one of them travels as a `409` is not its business.
- **`repository`** is SQL and nothing else. It also answers one question for the layer above
  the services: what kind of trouble the database is in.
- **`service`** is where a transaction begins and ends, and what happens inside it. It takes
  plain values and returns its own result types. One component in it, `PointsAccount`, is
  the only code that moves points; the purchase, redemption and refund services decide
  what should happen and ask it.
- **`api`** is the operations: three controllers, and where they are served. A controller
  translates what a service returns into the **API model** (`api.model`), which is the
  published contract: a test holds its field names to `docs/openapi.yaml`, requests
  included. A service result can change shape without the contract moving, and the other
  way round.
- **`api.http`** is what surrounds every request, whichever controller it is for: its
  correlation id, its size limit, the customer reference in its log lines, and the problem
  document a failure becomes wherever the failure is raised. The controllers do not use it.
- **`demo`** records the sample customers by calling the services, as any caller would.
- **`logging`** is the names used in log lines and nothing else: constants any layer may
  use, which themselves use nothing.

Which package may use which is a build rule
([config/checkstyle/import-control.xml](../config/checkstyle/import-control.xml)), so the
picture above cannot drift from the code. The servlet container's own types are allowed in
two named classes only, and the access check may know one thing about the API: where it
is served.
