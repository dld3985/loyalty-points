# loyalty-points

A backend for a retail loyalty program that any company can run as its own. A customer
makes a purchase and earns points, checks the balance, and redeems points for a reward.
Points expire, and expired points are never counted or spent. A purchase can be refunded
and its points taken back, and spending earns a tier.

Nothing about any one company is in the code. What a program is called, its currency, how
points are earned and expire, its tiers by name and its rewards are one file,
[deploy/program/program.yaml](deploy/program/program.yaml). The service describes its
program at `GET /api/v1/program`, so a front end carries none of it either.

Java 21, Spring Boot 4 with Spring JDBC, PostgreSQL 17, Maven. A REST API, and a Swagger UI
page for trying it. No product frontend.

> **Status: a demonstration, for local use only.** There is no authentication. See
> [Limitations](#limitations).

## Quick start

The only thing to install is **Docker** with Compose v2 (Docker Desktop, or Docker Engine
with the compose plugin). No JDK, no Maven, no database. From the repository root:

| On | Run |
|---|---|
| Windows | `powershell -ExecutionPolicy Bypass -File scripts\start.ps1` |
| Linux, macOS | `sh scripts/start.sh` |

That one command creates local secrets, builds the service inside Docker, starts everything,
waits until it is healthy, prints where everything is, and opens the Swagger UI page in a
browser. Add `-NoBrowser` (Windows) or `--no-browser` to leave the browser alone. It is safe
to run again, and is also how a code change is deployed: it rebuilds, replaces only what
changed, and keeps the data.

| What | Where |
|---|---|
| Swagger UI page, for trying every operation by hand | `http://127.0.0.1:18081` |
| API over plain HTTP, loopback only | `http://127.0.0.1:18080` |
| API over TLS (the stack's own certificate authority) | `https://localhost:18443` |

| To | Run |
|---|---|
| Stop, keep the data | `docker compose down` |
| Stop and delete the data | `docker compose down -v` |
| See what is running | `docker compose ps` |
| Read the service's log | `docker compose logs -f app` |

If something goes wrong:

- **"Docker is installed but not running"**: start Docker Desktop, or the Docker service.
- **A port is already in use**: copy `.env.example` to `.env`, change `LOYALTY_HTTP_PORT`,
  `LOYALTY_HTTPS_PORT` or `LOYALTY_DOCS_PORT`, and start again. The script prints the
  addresses actually in use.
- **Linux, "permission denied" running a script**: call it through `sh`, as shown.
- **Anything else**: `docker compose logs` shows why a container did not come up.

## Try it

Five sample customers are recorded when the stack starts, `sample-ava` to `sample-eli`: a
newcomer, a regular with a tier, a big spender, one who owes points after a refund, and one
whose points have expired. On the Swagger UI page, put one of their ids in `customerId`
under any operation and press *Execute*. Or record your own: any customer id, any amount,
any reward. Redeeming offers the example program's rewards in a list above the request
body. What is recorded stays until `docker compose down -v`.

The same operations from the browser's developer console: press F12 on that page, paste the
small helper from [docs/demo.md](docs/demo.md#from-the-browsers-developer-console) once, and each
step is then one line, with every request visible in the browser's Network tab:

```js
await loyalty('POST', '/customers/carol/purchases', { purchaseId: 'order-7001', amount: 620.00, currency: 'USD' })
await loyalty('GET', '/customers/carol/balance')
await loyalty('GET', '/customers/sample-ben/activity')
```

A 14-step walkthrough that earns, redeems, refunds into debt and reads it all back, what
each sample customer shows, the console steps in full, and the same calls with `curl`: [docs/demo.md](docs/demo.md).

## Make it your own program

Edit [deploy/program/program.yaml](deploy/program/program.yaml) and start the stack. The
file sets the program's name, its currency, points per currency unit, when points expire,
the tiers (any number, by any names, or none) and the reward catalog. The example in the
repository is *Example Rewards*: Silver, Gold and Platinum, three rewards, and a fourth
that is discontinued. Run without a program file, the service is a program with no tiers
and no rewards.

Every setting, and the secrets: [docs/configuration.md](docs/configuration.md).

## What is built

| Requirement | State |
|---|---|
| Earn: 1 point per $1, rounded down per purchase | Built |
| Check balance | Built |
| Redeem a catalog reward if the balance is sufficient | Built |
| Expiry after 12 months; expired points cannot be redeemed | Built, with three configurable offerings |
| Redemption consumes points closest to expiry first (stretch) | Built |
| Refunds, full or partial, with debt when the points were already spent (extended) | Built |
| Tier status (extended) | Built: the program's own tiers, any number, by any names |
| The program is configuration: name, currency, earn rate, expiry, tiers, rewards | Built: one file, and an operation that describes it |
| Run and test the demo from a developer console (stretch) | Instructions for the browser's developer console; nothing to install |
| Read-only views of what is recorded for a customer | Built: activity, purchases, grants of points, redemptions, refunds, debt |
| List of customers, for demonstrations | Built; off as shipped, on in the local stack |
| Sample customers, for demonstrations | Built: a one-shot job; off as shipped, on in the local stack |
| Log collection, metrics, alerting | Stubbed: the rules are written down, nothing runs them |

Full rules, decisions and numbered acceptance criteria: [docs/requirements.md](docs/requirements.md).

## Design

How the service is put together: its layers, the data it keeps, and the decisions that
shape both.

### Layers

```
  HTTP  ->  api  ->  service  ->  repository  ->  PostgreSQL
            |          |              |
            |          +--------------+----->  domain   (the rules; nothing but the JDK)
            +-- api.model  (what goes over the wire)
            +-- api.http   (what surrounds every request)
```

### Data model

Eleven tables in one PostgreSQL schema. An arrow runs from the table that holds a
reference to the table it refers to.

```
  expiry_policy                                               reward
       ^                                                        ^
       |                                                        |
  point_grant <---------- redemption_allocation ----------> redemption
   |   ^   ^
   |   |   |
   |   |   +------------- refund_allocation --------------> refund
   |   |                                                     ^   |
   |   |                                                     |   |
   |   +----------------- debt_entry ------------------------+   |
   |                      +n owed for a refund,                  |
   v                      -n paid from a grant                   |
  purchase <-----------------------------------------------------+

  customer      <---  purchase, point_grant, redemption, refund, debt_entry, ledger_entry
  ledger_entry  --->  the purchase, redemption or refund behind each line
```

| Table | One row for | Once written |
|---|---|---|
| `customer` | Each customer: an id the caller chooses, with no name or contact detail | Only its change counter moves; updating it is the lock on that customer |
| `purchase` | Each purchase: its amount in whole minor units, the points it earned and the rule that produced them | Never changes |
| `point_grant` | The points one purchase earned, with their own expiry, the expiry terms in force at the time, and how many are left | Only what is left changes, and only downwards |
| `reward` | Each reward in the program's catalog, with its cost | Changed only by the migration job, from the program file |
| `redemption` | Each reward a customer took, and what it cost | Never changes |
| `redemption_allocation` | Each grant a redemption drew points from, and how many | Never changes |
| `refund` | Each refund of a purchase, whole or part: the points it reversed and where they were found | Never changes |
| `refund_allocation` | Each grant a refund took points back from, and how many | Never changes |
| `debt_entry` | Each change in what a customer owes: owed for a refund, or paid off from a grant | Never changes |
| `ledger_entry` | Each change to a customer's points, signed: the journal. A transaction log kept beside the records; nothing is worked out from it | Never changes |
| `expiry_policy` | Each way of counting expiry that a program can choose | Changed only by a migration |

A balance, a debt total and a tier are in no table. Each is worked out when it is read, so
none can be stale and none needs a scheduled job:

- **Available points** are what is left on the customer's grants that have not expired.
- **Points owed** are the sum of the customer's debt entries.
- **The tier** comes from the points earned by purchases in the program's tier period, less
  what refunds of those purchases reversed.

The program itself is not data either. Its name, currency, earning rate, expiry and tiers
are a file read at start; only its rewards are copied into a table, because redemptions
refer to them.

The database holds some of this true whatever the service does. An id sent twice is
recorded once. A grant holds between nothing and what was granted. A refund's parts add up
to what it reversed. A journal line has the right sign and names its cause. Nothing can be
deleted, and of all those columns the running service can update two.

Every column with its rules, the indexes, what each operation writes, and the sums that
must always agree: [docs/data-model.md](docs/data-model.md).

### Decisions

- **Points are held as grants.** Each earning purchase makes one grant with its own expiry.
  Available points are the unexpired remainder, worked out when read, so expiry needs no
  scheduled job and a redemption takes the points closest to expiry first.
- **One lock per customer.** Every change to a customer's points takes the same row lock,
  so two redemptions cannot spend the same points.
- **Every write can be repeated.** A purchase id, a refund id or an `Idempotency-Key` sent
  twice returns the first result and changes nothing.
- **A refund of points already spent becomes debt**, recorded on its own and paid off by
  later purchases. A customer who owes points has none available; no grant goes negative.
- **The running service holds the least it needs.** Its database role can read, insert and
  update two columns. It cannot delete, change the schema or write the reward catalog;
  migrations and the catalog are applied by a separate one-shot job. Each process is
  handed only the secrets it uses.
- **A failure tells a caller nothing internal.** Every failure is a problem document with a
  stable code and a correlation id. The detail is in the log under that id, where a keyed
  reference stands in for the customer id.
- **Layered, and held there by the build.** The service is one business area, so it has
  one set of layers, and an import across them fails the build.
- **Tested against the real database, not a mock of it.** The lock, the constraints and
  the SQL are where the risk is, so whatever touches PostgreSQL is tested against
  PostgreSQL. Mocks stand in for the repositories in one place only: the unit tests of
  what each service decides. The cost is that most tests need Docker.

Each trade-off with its cost, and when a modular monolith would be the better structure:
[docs/architecture.md](docs/architecture.md). What every operation takes and answers:
[docs/openapi.yaml](docs/openapi.yaml).

## Limitations

- **No authentication or authorization.** Anyone who can reach the service can act for any
  customer. An extension point exists; no policy is supplied.
- Authentication, rate limiting and an API to administer the program are planned and not
  built. Each has a flag, off, and a `TODO` where it would attach.
- No rate limiting, and the amount of a purchase or refund is taken on the caller's word.
- Nothing collects logs, records metrics or raises alerts. The log is structured for it and
  the alert conditions are written down; both are a stub.
- One PostgreSQL container with a local volume and no backups. Local Docker Compose is the
  only deployment there is.
- One currency per deployment. The program is read at start: changing a tier or a reward
  means editing the file and starting again, and there is no API to manage it.
- The local stack switches on two demonstration aids that must stay off anywhere else: the
  list of every customer id, and the sample customers.

The full list: [docs/limitations.md](docs/limitations.md). What blocks a real release:
[docs/security.md](docs/security.md). Every release checkpoint with its state, and the work left
for later: [docs/release-readiness.md](docs/release-readiness.md).

## Working on the code

Needs a JDK, 21 or later; the Maven Wrapper fetches Maven. The tests other than the unit
tests also need Docker running.

```
sh mvnw verify        # format, style and layering checks, every test, coverage floors
sh mvnw test          # the checks and the unit tests only: no Docker needed
sh mvnw spotless:apply   # fix formatting
```

On Windows: `.\mvnw` in place of `sh mvnw`. Formatting, style and which package may use
which are checked at the start of every build and fail it. Details, and the layout of the
repository: [docs/development.md](docs/development.md).

## Documentation

| To | Read |
|---|---|
| Try every operation, step by step | [docs/demo.md](docs/demo.md) |
| Set up a program; settings and secrets | [docs/configuration.md](docs/configuration.md) |
| See the API contract | [docs/openapi.yaml](docs/openapi.yaml), or the Swagger UI page |
| Know what was asked for and what was decided | [docs/requirements.md](docs/requirements.md) |
| Understand the design and its trade-offs | [docs/architecture.md](docs/architecture.md) |
| See every table, column and rule in the database | [docs/data-model.md](docs/data-model.md) |
| Know what it does not do | [docs/limitations.md](docs/limitations.md) |
| Build, test and change the code | [docs/development.md](docs/development.md) |
| Know how the tests are built, what they cover, and their gaps | [docs/testing-strategy.md](docs/testing-strategy.md) |
| See which tool tests what, where it is set up, and why it was chosen | [docs/testing-strategy.md](docs/testing-strategy.md#tools) |
| Know what runs in the stack, or deploy it elsewhere | [docs/deployment.md](docs/deployment.md) |
| Review the security controls, scans and release blockers | [docs/security.md](docs/security.md) |
| Read the errors and logs, and what to alert on | [docs/observability.md](docs/observability.md) |
| See the load baseline | [docs/performance.md](docs/performance.md) |
| Know what was measured, and what was not | [docs/verification.md](docs/verification.md) |
| See whether it is ready to release, gate by gate, and what is left for later | [docs/release-readiness.md](docs/release-readiness.md) |
| Read the working session in which it was finished, as it happened | [docs/session-transcript.md](docs/session-transcript.md) |

## Verified

On Windows 11 with Docker Desktop: the full build and every test, the stack built from
nothing, the acceptance tests against it, the Swagger UI page, the walkthrough from the
browser's developer console, the security scans and a load baseline. No other host is tested: the service runs in a
container, and that was judged enough. What was measured, how, and what was not:
[docs/verification.md](docs/verification.md).
