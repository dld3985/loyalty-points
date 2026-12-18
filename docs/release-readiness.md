# Release readiness

Whether this can be released, checkpoint by checkpoint: the gate or goal, what holds it,
the result, and what is still open. It is the page to bring up to date before a release,
and the place where work left for later is listed.

**As of 2026-12-18, on the code as committed.** Each figure here is a headline copied from
the page linked beside it, which is where the figure is kept and explained. If the two
differ, that page is right.

## Verdict

| For | Ready | Why |
|---|---|---|
| A demonstration on one machine | Yes | Every gate that exists is met |
| Any use beyond localhost | **No** | There is no authentication, and 13 release blockers are open: [security.md](security.md#release-blockers-before-any-exposure-beyond-localhost) |

## Reading the tables

**State**

- **Met**: there is a gate or a goal, and the result meets it.
- **Not met**: there is one, and the result does not.
- **No goal**: it is measured, but nothing says what it should be. Proposals are under
  [Goals to agree](#goals-to-agree).
- **Not measured**: nothing measures it.

**Held by**

- **Build**: `mvnw verify` fails if it is not met. Nobody has to remember.
- **Script**: a script in the repository measures it when someone runs it, and a person
  reads the result. Nothing fails by itself.
- **Hand**: it was checked once, by hand or by a script that was not kept.

There is no pipeline. "Build" means the build on whichever machine runs it.

## Checkpoints

### It does what was asked

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Every test passes | 0 failures, 0 skipped | Build | 264 pass: 184 unit, 36 integration, 28 acceptance, 16 security | Met |
| Every acceptance criterion has a test | 40 of 40 | Hand: the table in [requirements.md](requirements.md#5-verification-criterion-to-test) | 40 of 40 | Met |
| Every security criterion has a test | 11 of 11 | Hand: [security.md](security.md#security-acceptance-criteria) | 11 of 11 | Met |
| The acceptance tests pass against the deployed stack | All that can run | Script: [testing-strategy.md](testing-strategy.md#acceptance-tests-against-a-deployed-stack) | 24 pass; 4 skipped, which must move the clock | Met |
| The stack starts from nothing with one command | Healthy, sample customers present | Script: `scripts/start` | Yes, in about 30 s | Met |
| The smoke test passes, the TLS endpoint included | All checks | Script: `scripts/smoke.ps1` | Passes | Met |

### The code is in order

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Formatting | No difference from the formatter's output | Build: Spotless | None | Met |
| Style | 0 violations of 43 checks | Build: Checkstyle | 0 | Met |
| Size | A method at most 80 lines, complexity at most 15, at most 10 parameters; a line at most 120 characters | Build: Checkstyle | Within all four | Met |
| Layering | No import across a layer | Build: import control | None | Met |
| Names other things depend on are written once | No literal log field name | Build: Checkstyle | None | Met |
| Compiler warnings | None set | Nothing: the compiler's lint warnings are not switched on | The build prints none | No goal |
| Bug patterns, by static analysis | None set | Nothing | | Not measured |

Why each rule is there: [development.md](development.md#code-standards).

### The tests can be trusted

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Lines of the rules run by the unit tests alone | At least 95 % | Build: JaCoCo | 97.1 % | Met |
| Lines of the services run by the unit tests alone | At least 90 % | Build: JaCoCo | 94.1 % | Met |
| Lines run by all tests together | None set | Reported by the build | 97.8 % of 1,932 | No goal |
| Branches run by all tests together | None set | Reported by the build | 84.6 % of 592 | No goal |
| A test fails when the code is wrong | None set | Hand: deliberate defects, one at a time | Each one planted was caught; no tool was run | No goal |
| The books balance after every sequence the tests record | Always | Build | Yes | Met |

By package, and the list of planted defects:
[testing-strategy.md](testing-strategy.md#coverage).

### It is secure enough to release

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Known vulnerabilities in the image, any severity | 0 | Script: Trivy | 0 in 24 targets | Met |
| Secrets or misconfiguration in the working tree | 0 | Script: Trivy | 0 | Met |
| Active scan of every operation | 0 failed, 0 warnings | Script: OWASP ZAP | 120 passed over 20 URLs; no `5xx` | Met |
| The service's database role can do no more than it needs | Read, insert, update two columns | Build | Yes | Met |
| No customer id, key or internal detail in a log line or an answer | None | Build | None | Met |
| Callers are authenticated | Required | Not built | | **Not met** |
| Release blockers | 0 open | Hand: the list in security.md | 13 open | **Not met** |

Scans, controls and blockers: [security.md](security.md). The scanner images are not
pinned to a version, and the scan script reports without failing.

### It is fast enough

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Throughput under the baseline load | None set | Script: `scripts/perf.ps1` | 977 requests a second, 16 callers, 60 s | No goal |
| Response time under that load | None set | Script | Median 5 ms; 95th percentile 76 ms; 99th 88 ms | No goal |
| Errors under that load | None set | Script | 0 of 59,593 | No goal |
| Every query on the busy paths uses an index | All | Hand: plans read after the run | All | Met |

The method, the environment and the limits of one 60-second run:
[performance.md](performance.md).

### It is right when requests arrive together

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Two requests cannot spend the same points | Never | Build: redemptions racing | Never | Met |
| A repeated request changes nothing | Always | Build: concurrent duplicates of a purchase, a redemption, a refund | Always | Met |
| Refunds cannot exceed their purchase | Never | Build: ten refunds racing | Never | Met |
| A failed operation leaves nothing behind | Nothing | Build: a write made to fail part-way | Nothing | Met |
| A balance read shows one moment | Always | Build: reads racing 60 refunds | Always, since the fix below | Met |
| One busy customer cannot starve the others | None set | Nothing | | Not measured |

### It can be run and watched

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Every failure is one log event with a stable code and a correlation id | Always | Build | Yes | Met |
| A busy or unreachable database is answered `503` with `Retry-After` | Always | Build | Yes | Met |
| Logs are collected, and something alerts on them | Required | A stub: the rules are written, nothing runs them | | **Not met** |
| Metrics | Required | Nothing | | **Not met** |
| Backups, and a restore that was tried | Required | Nothing | | **Not met** |
| A schema change applied to a database that holds data | Works | Nothing since the migrations became one baseline | | Not measured |

What is logged and what should alert: [observability.md](observability.md).

### The documents are true

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| The API description matches the service: routes, error codes, answers, examples, the rewards offered | No difference | Build | None | Met |
| The API description is valid | Valid | Hand: a linter | Valid; 2 warnings, for no licence and a placeholder server | Met |
| Its request shapes and value limits match the service | No difference | Nothing | | Not measured |
| The data model page matches the database | No difference | Hand: compared once | None then; nothing holds it since | Met, not held |
| Links between the pages resolve | 0 broken | Hand | 0 | Met, not held |

What was and was not verified, in full: [verification.md](verification.md).

### It can be released

| Checkpoint | Gate or goal | Held by | Result | State |
|---|---|---|---|---|
| Every gate runs on every change | A pipeline | Nothing: one person, one machine | | **Not met** |
| It runs on the hosts it is offered for | Each one tested | Hand | Windows with Docker Desktop only | **Not met** for Linux and macOS |
| A version, a tag, a record of changes | Each release | Nothing: `0.1.0-SNAPSHOT` and no tag. The commit history is the only record | | Not met |
| A licence | One chosen | Nothing | None. The repository is public, so without one nobody else may use the code | Not met |
| The image can be traced: pinned base, signature, list of contents | All three | Nothing | None | **Not met** |

## Reviews on 2026-12-18

Two questions were put to the code as it stood. Both were answered by reading every class
and, where something looked wrong, by trying it.

**Is every component a single shared instance, and safe to share?**

Yes. Every component is created once by the framework: none declares another scope, and
none is created by hand outside the tests. Collaborators arrive through the constructor
and are held in fields that cannot change. Two components hold a value that does change,
both on purpose: the expiry rules in force, read from the database once and kept, and the
clock of the sample-data job. Classes with nothing but constants or static methods cannot
be instantiated, and the build's style rules keep it that way. Nothing was changed.

**Is every transaction right?**

The operations that write are. Each is one transaction that takes the customer's lock
before it reads anything, so two changes to one customer cannot interleave. Every failure
is an unchecked exception, so every failure rolls the whole operation back. No transaction
is nested in another, and no method calls its own transactional method behind the
framework's back. A request never spans two transactions.

One defect was found in a read, and fixed:

- **A balance could show a moment that never existed.** The balance read asks two
  questions of the database: what is available, and what is owed. A refund that committed
  between the two was seen by the second only. Against the running service, with one
  customer being refunded into debt over and over, 320 of 34,350 balance reads showed 50
  points available and 50 owed at once; the customer only ever had one or the other. The
  read now takes both answers from one snapshot. A test was written first and failed; it
  passes now, and the same run against the service found 0 in 24,908. The cost was
  measured: about 9 % of throughput on the baseline load, which is 60 % balance reads
  ([performance.md](performance.md)). `FW-01` below would remove that cost.

No other read depends on two queries agreeing. Three smaller things were found and left,
`FW-02` to `FW-04` below.

## Goals to agree

Measured today with no goal. These are proposals for the builder to accept, change or
drop; none is in force.

| Measure | Now | Proposed |
|---|---|---|
| Lines run by all tests together | 97.8 % | A floor of 95 %, held by the build when every lane runs |
| Branches run by all tests together | 84.6 % | A floor of 80 % |
| Tests that fail when the code is wrong | By hand | A mutation-testing tool on the rules and the services; set the goal from its first result |
| Compiler warnings | Not switched on | All switched on, and none allowed |
| Bug patterns | Not measured | A static analyser in the build; none of high confidence allowed |
| Known vulnerabilities | 0 of any severity | None critical or high at release; lower ones listed with a decision each |
| Response time, baseline load | 95th percentile 76 ms | Set with whoever owns the product. Until then: no release slower than the last by more than the spread between repeated runs, which has not been measured |
| Release blockers | 13 | 0 |

## Future work

Everything known and not done. A feature that is planned has a flag, off, and a
`TODO(<flag>)` where it would attach. A smaller improvement has a `TODO(FW-nn)` where it
has one place in the code. Searching the source for `TODO(` lists both.

Size: **S** is hours, **M** a day or two, **L** more than that or waiting on a decision.

**Features**

| | What | Size | Where |
|---|---|---|---|
| `authentication` | Check who is calling, and that they may act for the customer | L | An extension point exists and is tested: [security.md](security.md#adding-authentication-later) |
| `rate-limiting` | Limit how often a caller may call. Needs authentication first | M | [configuration.md](configuration.md#features-not-built) |
| `program-admin-api` | Change tiers, rewards and the earn rate through the API. Needs the program held in tables | L | [configuration.md](configuration.md#features-not-built) |

**From the review of transactions**

| | What | Why it was left | Size |
|---|---|---|---|
| FW-01 | Read the balance in one query, in place of two on one snapshot | The snapshot is correct today; this would win back about 9 % of throughput | M |
| FW-02 | A purchase reads the time before it takes the customer's lock; a redemption and a refund read it after | No balance is wrong. A purchase kept waiting for the lock is stamped with when it arrived. Moving it changes what a customer's `createdAt` means | S |
| FW-03 | The event for a purchase, a redemption or a refund is logged before the transaction commits | If a commit fails, the event stays in the log, followed by the failure under the same correlation id. Counting events would count it. Not seen to happen | M |
| FW-04 | A sample customer's story is several transactions | A story refused part-way, under a program it does not fit, leaves its earlier steps recorded. Demonstration data only | S |
| FW-05 | Requests waiting for one customer's lock each hold a database connection | With ten connections, one very busy customer could keep others waiting. Needs rate limiting, or a queue per customer. Not measured | L |

**Data**

| | What | Why it was left | Size |
|---|---|---|---|
| FW-06 | Journal entries for points that expire and for manual adjustments | Both entry types are reserved. Expiry needs something to run on a schedule, which the design avoids so far | L |
| FW-07 | One name for a reference to another table's number: `..._ref` in most places, `..._id` in three | Renaming touches the baseline schema, the queries and the tests that read those columns | M |
| FW-08 | A test that holds [data-model.md](data-model.md) to the schema | It was compared once, by a script that was not kept | S |
| FW-09 | Retention and erasure of a customer's records | Undecided. Nothing can be deleted, by design of the database role | L |

**Gates**

| | What | Why it was left | Size |
|---|---|---|---|
| FW-10 | A pipeline that runs the build and the scans on every change | The repository was local, with no remote, until the day this page was written | M |
| FW-11 | Static analysis, compiler warnings and a dependency check in the build | The scans cover dependencies today, by script | M |
| FW-12 | A mutation-testing tool | Defects are planted by hand | M |
| FW-13 | The API description linted by the build, and its request shapes checked against the service | Linted by hand; answers are checked, requests are not | M |
| FW-14 | Scanner versions pinned, and a scan that fails when it finds something | The script reports; a person reads | S |

**Performance and operation**

| | What | Why it was left | Size |
|---|---|---|---|
| FW-15 | A baseline with a warm-up, repeated runs, and refunds, tiers and history in the mix | One 60-second run says little about spread | M |
| FW-16 | Log collection, metrics and alerts | Stubbed by decision | L |
| FW-17 | Backups and a restore test; TLS inside the stack; secrets from a vault | Local demonstration | L |
| FW-18 | Base images pinned by digest, a signed image, a list of its contents | Local demonstration | M |

Smaller still, and listed where they belong:
[limitations.md](limitations.md#left-for-later).

## Before a release

1. `mvnw clean verify`: every test, the style and layering rules, the coverage floors.
2. `scripts/start` on a machine with an empty database: the stack comes up healthy.
3. `scripts/smoke.ps1`, then the acceptance tests against the stack.
4. `scripts/security-scan.ps1`: read all three reports.
5. `scripts/perf.ps1` on a stack rebuilt from nothing: compare with the last run.
6. Bring this page up to date: the date, each result, each state.
7. Read the blockers in [security.md](security.md#release-blockers-before-any-exposure-beyond-localhost).
   Any still open means the release is for one machine only.
