# Building, testing and changing the code

Running the stack needs no build of your own. Building, testing or changing the code needs
a **JDK, 21 or later**; the Maven Wrapper in the repository fetches the right Maven itself.

## Build

| To | Linux, macOS | Windows |
|---|---|---|
| Check, test and package everything | `sh mvnw verify` | `.\mvnw verify` |
| Build the jar without running tests | `sh mvnw -DskipTests package` | `.\mvnw -DskipTests package` |
| Check formatting, style and layering only | `sh mvnw validate` | `.\mvnw validate` |
| Fix formatting | `sh mvnw spotless:apply` | `.\mvnw spotless:apply` |

The jar is `target/loyalty-points-0.1.0-SNAPSHOT.jar`.

The image build inside Docker compiles and packages only. It runs neither the checks below
nor the tests, so that starting the stack never depends on them, and nothing stops someone
from starting a stack built from code that would fail `verify`. `verify` is where code is
accepted.

## Code standards

Consistent code is enforced, not requested. Two tools run in Maven's `validate` phase, so
`test`, `verify` and `package` all start with them, and a violation fails the build before
anything compiles. They took about 3.5 seconds here.

- **Formatting**: Spotless with palantir-java-format, over main and test code.
  Indentation, wrapping, import order and unused imports are whatever the formatter
  produces. There is nothing to configure and nothing to discuss; `spotless:apply`
  rewrites the files.
- **Style**: Checkstyle with the rules in
  [config/checkstyle/checkstyle.xml](../config/checkstyle/checkstyle.xml), over main and
  test code: the rules a formatter cannot apply. Lines up to 120 columns, methods up to 80
  lines, bounded complexity and parameter counts, naming, and a list of mistakes that
  compile (an empty `catch` with no reason, a `switch` without `default`, `==` on strings,
  a printed stack trace). Each rule has its reason beside it. A rule that gets in the way
  of clear code is changed there, not suppressed in the code; nothing is suppressed today.
- **Layering**: the same Checkstyle run holds each package of the main code to what it
  may use ([config/checkstyle/import-control.xml](../config/checkstyle/import-control.xml)).
  The rules of the program use nothing but the JDK; SQL stays in one package and HTTP in
  another. An import across a line fails the build. Which layer is which: [architecture.md](architecture.md#layers).
- **Names written once**: a name that something else depends on is a constant in one place,
  not a string typed where it is used. Log fields, events and causes are in
  `logging/LogFields`, and the same Checkstyle run refuses a log field name typed anywhere
  else. Where the API is served is in `api/ApiRoutes`, the job profiles in
  `config/AppProfiles`, and the settings a process cannot start without in
  `config/RequiredSettings`. SQL column names stay beside the SQL they belong to.
- **Settings, not numbers**: a value someone running the service might change is a setting
  in `application.yaml` with its bounds checked at startup. A bound that is part of the
  published API, such as the largest page, is a named constant.

`verify` also holds a floor under how much of the rules and the services the unit tests
run, measured by JaCoCo. The figures, and what they do and do not say, are in
[testing-strategy.md](testing-strategy.md#coverage).

A feature that is planned and not built is marked `TODO(<flag>)` where it would attach, and
has its flag in `application.yaml`: [configuration.md](configuration.md#features-not-built).
There are no other `TODO` comments in the code today; nothing enforces that.

[.editorconfig](../.editorconfig) gives an editor the same basics (encoding, line endings,
indentation) for every file type. The checks above cover Java only; shell and PowerShell
scripts, YAML, SQL and Markdown are held to `.editorconfig` by whichever editor honours it.

## Test

Everything but the unit lane needs Docker running: the tests start their own PostgreSQL
container and leave the running stack alone.

```
sh mvnw test          # the checks, then unit tests only: no Docker needed
sh mvnw verify        # the checks, then unit + integration + acceptance + security,
                      # then the coverage floors
```

On Windows: `.\mvnw test`, `.\mvnw verify`. A full run took about a minute here.
Coverage reports are written to `target/site/jacoco` (the unit lane) and
`target/site/jacoco-all` (all lanes).

What each lane covers and how many tests it has, how the tests are built, how to run the
acceptance tests against the running stack, and what the tests miss:
[testing-strategy.md](testing-strategy.md).

Three helper scripts are Windows PowerShell only: `scripts/smoke.ps1` (purchase, balance,
redeem and the TLS endpoint against the running stack), `scripts/security-scan.ps1` and
`scripts/perf.ps1`. On other systems the acceptance run against the stack covers what the
smoke test does; the scans and the load test have no equivalent here.

## Run the service outside its container

For running or debugging the service from an IDE or a terminal. The stack by itself
publishes no database port, so start it with the development overlay, which publishes
PostgreSQL on 127.0.0.1 and nothing else:

```
docker compose -f compose.yaml -f compose.dev.yaml up -d --wait
```

Then start the service from the repository root with three environment variables:

| Variable | Value |
|---|---|
| `LOYALTY_DB_URL` | `jdbc:postgresql://127.0.0.1:15432/loyalty` |
| `LOYALTY_SECRETS_DIR` | `secrets` |
| `LOYALTY_PROGRAM_FILE` | `deploy/program/program.yaml` |

```
sh mvnw spring-boot:run       # Windows: .\mvnw spring-boot:run
```

or run `LoyaltyPointsApplication` from the IDE with the same variables. It listens on
port 8080 (`SERVER_PORT` moves it), beside the containerised service on 18080, and both
use the one database. It reads the database password and the log key from the files the
start command generated in `./secrets`; that works because each file is named for the
setting it holds.

When finished, `docker compose -f compose.yaml -f compose.dev.yaml down` followed by the
usual start command puts the stack back without the database port. The data is kept.

## Repository layout

```
src/main/java/com/loyaltypoints
  domain/       pure rules: earning, expiry arithmetic, redemption order, refunds, tiers
                (no Spring, no SQL)
  service/      transactions: PurchaseService, BalanceService, RedemptionService,
                RefundService, TierService; PointsAccount, the one place points move;
                HistoryService (read-only); ProgramService; CatalogSetup, which applies
                the rewards in the migration job; the startup check of the configured rules
  repository/   Spring JDBC repositories; classification of database failures
  api/          REST controllers (a customer's points, history views, the program), and
                where the API is served
  api/http/     what surrounds every request: correlation id, body size limit, customer
                reference for logs, problem-document errors and their log events, error
                code to HTTP status, container error page
  api/model/    the API model: request bodies and answers, as published in the description
  security/     AccessPolicy extension point
  config/       validated configuration, required settings, job profiles, clock
  demo/         the sample-data job and its clock (profile "seed")
  logging/      the names used in log lines: fields, events, causes
src/main/resources/db/migration   Flyway: the schema, and the expiry offerings
compose.yaml    the stack; compose.dev.yaml publishes the database for development,
                compose.perf.yaml adds statement timing for a load run
scripts/        start (one command), secrets; smoke, scan and load tests (Windows only)
config/         Checkstyle rules: style, and which package may use which
deploy/         the example program, PostgreSQL role script, Caddy proxy configuration
                (TLS, Swagger UI page), alert rules (a stub nothing loads)
perf/           Gatling simulation (separate Maven build), seed and plan SQL
docs/           one page per subject, indexed in the README; the OpenAPI description
```
