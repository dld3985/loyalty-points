# Testing strategy

Five lanes, cheapest first. Each catches a different kind of mistake; none substitutes for another.
Before any of them, every Maven build checks formatting, style and layering and stops if
one fails: [development.md](development.md#code-standards).

| Lane | Tests | What it proves | Needs |
|---|---|---|---|
| Unit | 184 | What each service decides, with the database stood in for; rounding, expiry arithmetic (leap day, zones, daylight saving), redemption order, refund arithmetic, tiers, validation, paging, error-code and customer-reference contracts, the API model against the API description | JDK only |
| Integration | 36 | Stored data, concurrent retries, redemptions and refunds, a balance read while refunds commit, rollback, books that balance after refunds and debt, a busy or unreachable database, configurable offerings, startup refusal, features that are not built, the customer list switch, expired grants, the sample-data job, other programs than the example and the catalog following them, the API description against the service | Docker |
| Acceptance | 28 | Each numbered criterion, black-box over HTTP | Docker |
| Security | 16 | Injection, oversized input, error and log hygiene including requests the server refuses and failures after a response has started, database privileges, access-policy seam. The scans are separate: `scripts/security-scan.ps1` | Docker |
| Performance | none | A measured baseline with no pass/fail target: `scripts/perf.ps1` | Compose stack |

`./mvnw test` runs the unit lane. `./mvnw verify` runs the four test lanes, 264 tests, in
about a minute here. The count for each lane is kept on this page only.

`./mvnw` in this page is `sh mvnw` on Linux and macOS, where the file may not be marked
executable, and `.\mvnw` on Windows. The scripts named `.ps1` run on Windows only.

`./mvnw verify` runs unit tests under Surefire (`*Test`) and the other three under Failsafe
(`*IT`, `*AT`). Run one lane alone with tags or names:

```
./mvnw verify -DskipUnitTests "-Dit.test=*AT"     # acceptance only
./mvnw verify -DskipUnitTests -Dgroups=security                  # security only
```

## Tools

What each tool checks, where it is set up, and why it was chosen. Versions are the ones in
the build files on 2026-12-18.

**In every build** (`mvnw validate`, and so `test` and `verify`):

| Tool | Checks | Where | Why this one |
|---|---|---|---|
| Spotless 3.12.0 with palantir-java-format 2.103.0 | Layout of all Java, main and test | `pom.xml`; fix with `mvnw spotless:apply` | A formatter with no options: nothing to configure and nothing to argue about |
| Checkstyle 14.5.0 | The style rules a formatter cannot apply; which package may use which (its ImportControl check); and that a log field name is not typed where it is used | `config/checkstyle/checkstyle.xml`, `config/checkstyle/import-control.xml` | One tool holds both style and architecture, and fails the build before anything compiles |

**In the tests** (`mvnw test`, `mvnw verify`):

| Tool | Checks | Where | Why this one |
|---|---|---|---|
| JUnit Jupiter 6.1.3 | Runs every test. Surefire runs `*Test` (unit); Failsafe runs `*IT` and `*AT` (integration, security, acceptance) | `src/test/java`; lanes are split in `pom.xml` | The standard runner; class-name suffixes and tags are enough to run one lane alone |
| AssertJ 3.27.7 | Assertions | Every test | A failure reads as a sentence, and one assertion can check a whole list |
| Testcontainers 2.0.5 with PostgreSQL 17 | Gives the integration, acceptance and security lanes a real database, set up by the deployment's own role script and migration job | `support/TestApp.java` | The rules depend on PostgreSQL's locks, constraints and role privileges. An in-memory database or a mock has none of them |
| The JDK's HTTP client, and a plain socket | Calls the running application over HTTP, as a caller would; the socket sends requests no client would | `support/Http.java` | Black-box, and no code shared with the service. Only a socket can send an oversized header or a broken request line |
| Spring Boot's output capture | Reads what the application logged during a test | The log and security tests | Logs are asserted as the JSON events an operator's tooling would receive |
| Awaitility 4.3.0 | Waits for a log line or a recovery | Four test classes | No fixed sleeps: a test waits as long as it needs and no longer |
| SnakeYAML 2.7 | Reads `docs/openapi.yaml` as data | `ApiBoundaryTest`, `OpenApiContractIT` | Holds the hand-written API description to the code |
| Mockito 5.24.0 | Stands in for the repositories in the service unit tests, and nowhere else | `ServiceFixture` in `src/test/java/com/loyaltypoints/service`; started with the test JVM in `pom.xml` | What a service decides can be tested in milliseconds, and a failure names the layer. What the database does is never mocked |
| JaCoCo 0.8.16 | Which lines and branches the tests ran: the unit lane alone, and all lanes together | `pom.xml`; reports in `target/site/jacoco` and `target/site/jacoco-all` | Shows what no test runs, and holds a floor under the unit tests of the rules and the services |

Mocks are used in one place. The service unit tests replace the repositories, so that what a
service decides can be tested without a database. Every other test starts the real
application against the real database. The reasoning is a trade-off in
[architecture.md](architecture.md#trade-offs).

**Against the running stack** (each run by hand; the scripts are Windows PowerShell):

| Tool | Checks | Where | Why this one |
|---|---|---|---|
| The acceptance suite, pointed at the stack | The same numbered criteria, against the image that was built | See "Acceptance tests against a deployed stack" below | The tests that accept the code also accept the deployment |
| PowerShell and `curl` | A purchase, the balance, a redemption, and the TLS endpoint with and without the stack's certificate authority | `scripts/smoke.ps1` | Answers "is it up and wired together" in seconds, with nothing to install |
| Trivy 0.77.0 | Known vulnerabilities in the image's operating-system packages and Java libraries; secrets and Dockerfile misconfiguration in the working tree | `scripts/security-scan.ps1`; results in [security.md](security.md#scans) | One scanner covers all three, and it runs in a container |
| OWASP ZAP, stable image | An active scan of every operation of the running API | `scripts/security-scan.ps1` | It reads `docs/openapi.yaml`, so every documented operation is attacked without a scan script to maintain |
| Gatling 3.17.0 | Throughput and response-time percentiles under a fixed load mix | `perf/` (a separate Maven build), `scripts/perf.ps1`; results in [performance.md](performance.md) | The load is code, kept beside the service; a separate build keeps its libraries out of the service |
| `pg_stat_statements` and `EXPLAIN ANALYZE` | Time per SQL statement during the load, and the plan of each hot query | `compose.perf.yaml`, `perf/sql/explain.sql` | Shows whether time goes in the database or in the service |

**By hand, and not in the repository:**

| Tool | Checks | Why it is not in the build |
|---|---|---|
| Redocly CLI (`npx @redocly/cli lint docs/openapi.yaml`) | That the API description is valid OpenAPI and follows the recommended rules | It needs Node, which nothing else here does |
| The browser's developer console, with the calls in [demo.md](demo.md#from-the-browsers-developer-console) | The demonstration, call by call, with each request, status and correlation id in view | It is for a person to explore with; the acceptance tests make the same calls on their own |
| Browser automation of the Swagger UI page | That operations can be run from the page and answer as described | The page is a demonstration aid; see "Known gaps" |

What is deliberately absent (a mutation-testing tool, static analysis beyond the style
rules) is listed under "Known gaps".

## How the lanes are built

- **Services without a database.** The unit lane tests each service with the repositories
  stood in for (`ServiceFixture`) and everything else real: the rules, the currency, the
  component that holds a customer's points. A test says what the database holds, calls the
  service, and checks what it decided and what it asked the database to store, in order
  where order matters: the lock before the read, the debt before the spend. These tests
  cannot tell whether the SQL is right. The lanes below do that.
- **One real database.** Integration, acceptance and security tests share a single PostgreSQL
  17 container (Testcontainers). It is initialised by the same role script
  (`deploy/postgres/init/01-roles.sh`) and migrated by the same `migrate` job that a
  deployment uses, so the tests exercise the real privileges, not a superuser shortcut.
- **The real application.** The integration, acceptance and security tests start the actual
  Spring Boot application on a random port and talk to it over HTTP. No mocks of the
  service, the repositories or the database.
- **A clock the tests control.** The application reads time from one place. Tests replace
  the clock to stand immediately before, at, and after an expiry instant.
- **Faults injected in the database.** Rollback tests install a temporary trigger that fails
  one insert for one customer, then check that nothing partial was stored.
- **Isolation by unique ids.** Every test uses fresh customer and purchase ids. Nothing is
  cleaned up, deliberately: the application role cannot delete, and the tests respect that.
- **Configuration variants.** Tests that need a different expiry offering, zone or mode
  start a second application instance over the same database with overrides.
- **Settings that are not the defaults.** The test application is told a `Retry-After`
  other than the one the service ships with, and a unit test sets the tolerance for a
  purchase dated in the future to zero, so both show that the setting is what is used.
- **A database made slow or unavailable.** One test holds a customer's row lock from a
  second connection until the service's lock timeout expires. Another forbids the service's
  role to log in and kills its connections, then sends requests until both shapes of an
  outage have been seen: a pooled connection dying in use, and the pool failing to open a
  new one. Both then check that service resumes without a restart.
- **Requests written by hand.** An HTTP client refuses to send a request with oversized
  headers or an illegal character in its path, and hides a response that ends halfway. Two
  security tests therefore write the request to a plain socket and read back exactly the
  bytes the server sent. The oversized request is sent in a single write and nothing
  follows it, so the server reads all of it before answering and the connection is not
  reset under the test.
- **A failure after the response has started.** A test-only filter writes part of an answer,
  flushes it, and throws. The test checks what a caller receives (the status already sent,
  the partial body, no terminating chunk, nothing appended) and what is logged.
- **The line between the layers, without starting anything.** `ApiBoundaryTest` reads the
  controllers and the API model by reflection and `docs/openapi.yaml` as data. It fails if
  an operation takes or returns anything but the API model, if a model field is not in the
  description or a described field not in the model (request bodies included, which no
  other test checks), or if a model class has no schema.
- **The sample-data job as a deployment runs it.** `SampleDataIT` starts the application
  under its `seed` profile against the test database three times: with the setting off,
  then on, then on again. It checks that off records nothing, that the second run changes
  no row count, that the stored points of all five customers add up (`Books`), and that the
  customer with debt and the one with expired points are in the state their stories imply.
- **Other programs than the example.** `ProgramIT` starts the same service under a second
  program file (other tier names, a tier everyone holds, ten points per unit), and under no
  program file at all, and checks that nothing of the example program survives. It runs the
  migration job with the second program against the test database to see the catalog
  follow it, then runs it again with the example to put the catalog back.
- **Test classes by topic.** The acceptance criteria are in seven classes under
  `acceptance/` and the security criteria in six under `security/`, named for what they
  cover. `"-Dit.test=*AT"` runs every acceptance test.
- **History read back against a known story.** The history tests record a fixed sequence
  (earn, spend, refund into debt, earn out of it), then read each view and check it against
  what that sequence must have stored, including sums that have to agree with the balance.
  They read through the API only; `Books` checks the same arithmetic in the database.
- **A second shared application.** The customer list is off in the default configuration,
  so tests that need it on use one more application instance over the same database,
  started once for the test run.
- **Logs read as data.** Log assertions parse the captured output as the JSON events an
  operator's tooling would receive, select them by correlation id, and reject a line with a
  repeated key. They do not search for substrings.
- **Books that must balance.** After refunds, debt and repayment the tests check, in the
  database, that every grant's remaining points are what it was granted less what redemptions,
  refunds and debt repayments took from it, that the journal is exactly what the purchases,
  redemptions and refunds would rebuild, and that the signed journal equals points held
  less points owed.
- **The API description.** `OpenApiContractIT` compares `docs/openapi.yaml` with the routes
  the service maps and the error codes it defines, in both directions. It also makes one
  real call for every kind of answer, including the variants where an optional part is
  absent, and checks each against its documented schema: no field the description does not
  mention, none missing that it calls required, and the documented types. The examples in
  the description are held to the same check. Misnaming one documented field was tried and
  the test failed on it. The rewards the Swagger UI page offers to choose from when
  redeeming are held to the example program's file, by code, name and cost.

## Acceptance tests against a deployed stack

The acceptance suite takes its target from one property, so the identical tests run against
the Compose deployment (and through it, the Java 21 runtime image):

```
./mvnw verify -DskipUnitTests "-Dit.test=*AT" "-Dloyalty.acceptance.base-url=http://127.0.0.1:18080"
```

Four tests (AC-14, AC-15, AC-27, AC-30) are skipped in this mode because they must move the clock.

## Coverage

Measured by JaCoCo in every `./mvnw verify`. These figures are from 2026-12-18 and are kept
on this page; the totals are repeated in [release-readiness.md](release-readiness.md). A
few branches depend on timing, so the last digit moves from run to run.

| Package | Lines | Unit lane alone | All lanes |
|---|---|---|---|
| `domain`, the rules | 241 | 97.1 % | 97.5 % |
| `service` | 572 | 94.1 % | 100 % |
| `repository` | 395 | 3.5 % | 98.5 % |
| `api`, the controllers | 33 | 0 % | 100 % |
| `api.http` | 302 | 13.6 % | 92.4 % |
| `api.model` | 191 | 0 % | 100 % |
| `config` | 93 | 69.9 % | 100 % |
| `demo` | 78 | 0 % | 92.3 % |
| `security` | 24 | 0 % | 100 % |
| Whole application | 1,932 | 46.2 % | 97.8 % |

Of 592 branches, all lanes together ran 84.6 %.

- **Enforced.** `verify` fails if the unit tests alone run less than 95 % of the lines of
  `domain` or 90 % of `service`. The floors are what was measured, rounded down. They stop
  a new rule or new service code arriving without a unit test; they are not a target to
  chase. They are two properties in `pom.xml`. The gate was tried: with the floor for
  `service` set above what the tests reach, the build failed and named the package.
- **Reported only.** Coverage by all lanes together, in `target/site/jacoco-all/index.html`;
  the unit lane's is in `target/site/jacoco/index.html`. There is no floor on the total, so
  that running one lane alone does not fail the build.
- **By design.** The SQL and the HTTP layer are covered by the lanes that use the real
  database and the real application, and hardly at all by the unit lane.
- **Not said by these numbers.** A covered line was run, not checked. The next section is
  the evidence that the tests assert something.

## Checking that the tests can fail

A test that cannot fail proves nothing. These deliberate defects have been tried:

- Five imports across the layering rules, one at a time. Each failed the build and was
  removed.
- The per-customer lock was removed. `concurrentRedemptionsNeverOverspend` and
  `concurrentRetriesOfOneRedemptionSpendOnce` both failed, and passed again when it was restored.
- The container error page and the suppression of database error detail were both switched
  off. `errorsRevealNoInternals`, `securityHeaders`,
  `failuresOutsideTheApplicationAreAnsweredAndLogged` and
  `databaseErrorDetailStaysOutOfLogsAndResponses` failed, and passed again when restored.

- The container error page was switched off again, for the test added last.
  `requestsNoClientWouldSendAreRefused` failed on the first of its three requests, and
  passed again when it was restored.
- Five defects in the history views, one at a time, each caught by the test named and each
  restored: a cursor that skips a record (`ac34_`); the customer list served regardless of
  its setting (`customerListIsOffUnlessSwitchedOn`); a grant showing its stored expiry instead
  of the one in force (`grantsShowTheExpiryInForce`); the access policy not told the route
  (`accessPolicySeamGuardsEveryRoute`); the journal read oldest first (`ac33_`).

- Three in the API boundary (an operation returning a service type; a request field the
  description lacks; an answer field renamed), each caught by `ApiBoundaryTest`. Two in the
  sample-data job (ignoring its setting; never setting its clock back), each caught by
  `SampleDataIT`. Six more imports across the layering rules added with them, each refused
  by the build.

- The sample-data job asked for the log key, which it never uses. `SampleDataIT` was
  changed to run the job without the key and failed until the job stopped asking.
- Four defects in the services, one at a time, for the service unit tests: a redemption
  that no longer pays what is owed first; a refund that accepts another customer's
  purchase; a grant still shown as available at its expiry instant; a repeated purchase
  that ignores a changed amount. Each failed exactly one unit test, the one named for that
  rule, and was restored.
- A log field name typed where it is used, in place of its constant. The build refused it.
- Three imports across the layering rules after the packages were reorganised: a controller
  reaching into the repository layer, request plumbing using the servlet container, and a
  service reaching into `api.http`. Each was refused.
- Three defects in logging and error handling, found in a last review. For two the test
  was written first and failed against the code as it stood: a controller failing after it
  had begun its answer, and a caller hanging up. For the third, a refusal logged twice,
  the fix was taken out again and the new test failed.
- A reward's cost changed in the list the Swagger UI page offers. The test that holds
  that list to the program file failed.
- A balance read at the default isolation. `aBalanceReadDuringARefundSeesOneMoment` was
  written first and failed against the code as it stood, on a balance with 50 points
  available and 50 owed; it passes with the read on one snapshot.
- A journal entry written with a time one second off. The sums still agreed, so the older
  checks passed; the check that the journal is what the records would rebuild failed in
  seven tests.

No other mutation was tried. `failureAfterTheResponseHasStarted` was not given one: it
failed against the code as it stood when the test was written, which is how three defects
in that path were found.

## Known gaps

- No mutation-testing tool. Deliberate defects are planted by hand (above); coverage says
  which lines ran, not which are checked.
- The service unit tests check what a service asks of the database in terms of the
  repositories' methods. If a repository came to mean something else without its signature
  changing, they would still pass; only the lanes with the real database would notice.
- `docs/openapi.yaml` is hand-maintained. Tests check its routes, error codes, answer fields
  and examples against the service, and the rewards it offers against the example program.
  Nothing checks its request shapes, its value limits
  (patterns, minimums), or the table of codes in each operation's description. A linter was
  run on it by hand (`npx @redocly/cli lint docs/openapi.yaml`); it is not part of the build.
- No static analysis beyond the style rules: no bug-pattern or dependency-vulnerability
  check in the build. Repeated blocks were looked for once, by hand.
- The format and style checks cover Java only. Shell and PowerShell scripts, YAML, SQL and
  Markdown are held to `.editorconfig` by whichever editor honours it, and by nothing else.
- The Swagger UI page has no automated test. Every operation was run from it once, in a
  browser, on 2026-12-17. Of the history views, the activity, the grants and the customer
  list were run from it by browser automation; the other five were not.
- The history tests use a handful of records per customer. Paging is followed across three
  pages of two; nothing reads a history of thousands.
- No test reads a history while the same customer is being changed.
- No test asserts the log fields of the refund and debt events.
- Performance has one short run on one machine; see [performance.md](performance.md).
- An outage is simulated by refusing the service's logins, not by stopping PostgreSQL. A
  stopped database was tried once by hand on the Compose stack (`503`, then recovery); no
  test repeats it. A slow network, a partial outage and a failover are untested.
- The two tests that write to a plain socket depend on how the server reads and closes a
  connection. Each passed six times in a row, in the full run on Windows and in the full run
  on Linux; that is the whole of the evidence that they are stable.
- The start scripts and the secrets script have no automated test. They were run by hand on Windows; see [verification.md](verification.md).
