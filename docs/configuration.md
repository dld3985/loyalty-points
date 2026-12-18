# Configuration

Two things are configured: **the program**, which is what a company changes to make the
service its own, and **how a deployment behaves**. Secrets are kept apart from both.

## Where each kind of setting lives

The settings are in five places, two of them outside `src`.

| What | Where | How it is changed |
|---|---|---|
| The program: name, currency, earn rate, expiry, tiers, rewards | [deploy/program/program.yaml](../deploy/program/program.yaml), mounted into the containers | Edit the file and start again |
| How the service behaves: the database connection and pool, limits, features, demonstration aids, logging, the HTTP server, health endpoints | [src/main/resources/application.yaml](../src/main/resources/application.yaml): one file, every default | An environment variable overrides any single value |
| What differs in the two one-shot jobs | [application-migrate.yaml](../src/main/resources/application-migrate.yaml), [application-seed.yaml](../src/main/resources/application-seed.yaml) | Not meant to be changed by a deployment |
| The schema | [src/main/resources/db/migration](../src/main/resources/db/migration) | A new migration file |
| The database roles and their timeouts | [deploy/postgres/init/01-roles.sh](../deploy/postgres/init/01-roles.sh) | Runs once, when the data directory is first created |
| The containers: the database server, images, CPU and memory limits, networks, published ports | [compose.yaml](../compose.yaml); the values it passes through are in `.env.example`. Two overlays add to it: [compose.dev.yaml](../compose.dev.yaml) publishes the database for development, [compose.perf.yaml](../compose.perf.yaml) adds statement timing for a load run | Edit `.env`, or the file |
| TLS and the Swagger UI page | [deploy/caddy/Caddyfile](../deploy/caddy/Caddyfile) | Edit the file |
| Secrets | `./secrets`, generated | See [Secrets](#secrets) |

Some files a reader may look for are absent on purpose:

- **No data-source class.** Spring Boot builds the connection pool from the `spring.datasource`
  values in `application.yaml`.
- **No logging configuration file.** The JSON log format is two lines of `application.yaml`.
- **No file per environment** (`dev`, `test`, `prod`). One set of defaults, and each
  deployment differs only by environment variables, its program file and its secrets.
- **No test settings file.** The tests pass their settings to the application they start,
  in `TestApp`.
- **No PostgreSQL configuration file.** The server runs on the image's defaults; see below.

## The program

Everything that makes this the *Example Rewards* program is in one file,
[deploy/program/program.yaml](../deploy/program/program.yaml). Edit it and start the stack:

| In the file | Decides | Example program |
|---|---|---|
| `program.name` | What the program is called | Example Rewards |
| `currency` | The one currency purchases are accepted in | USD |
| `earn.points-per-unit` | Whole points per whole currency unit, rounded down per purchase | 1 |
| `expiry.*` | When points expire: one of three offerings, the time zone, the month-end rule | 12 calendar months, to the end of that day, UTC |
| `tiers.levels` | The tiers: any number, by any names, lowest first. A level at 0 is a tier everyone holds; no levels means no tiers | Silver 500, Gold 2,000, Platinum 5,000 |
| `tiers.window-months` | How far back purchases count towards a tier | 12 |
| `rewards` | The catalog: code, name, cost. A reward dropped from the list is kept, inactive, because past redemptions name it | Free coffee 50, Free lunch 150, Tote bag 300 |

- The service ships with none of it: run without a program file, it is a program with a
  placeholder name, no tiers and no rewards.
- `GET /api/v1/program` returns the program as configured, and `GET /api/v1/rewards` the
  catalog, so a front end shows the program's own names and numbers without holding a copy.
- Rewards are applied to the database by the migration job on every start; the rest is
  read by the service as it starts.
- [src/test/resources/programs/coffee-shop.yaml](../src/test/resources/programs/coffee-shop.yaml)
  is a second program, with other tier names, a tier every customer holds and ten points
  per unit. The tests run the same service under it to show nothing is tied to the example.
- The five sample customers are written for the example program. Under another program a
  sample customer whose story no longer works (a reward that is gone, say) is skipped with
  a warning.

## Deployment settings

Ports, demonstration aids and limits have safe defaults in
`src/main/resources/application.yaml` and can be overridden by environment variable. For the
Compose stack, copy `.env.example` to `.env` and edit; it lists the ones Compose passes
through. An environment variable also overrides a single value of the program file.

| Setting | Default | Meaning |
|---|---|---|
| `LOYALTY_HTTP_PORT`, `LOYALTY_HTTPS_PORT`, `LOYALTY_DOCS_PORT` | `18080`, `18443`, `18081` | Ports on 127.0.0.1 for the API, the API over TLS, and the Swagger UI page. Compose only |
| `LOYALTY_IMAGE` | `loyalty-points:local` | Name and tag of the image the stack builds and runs. Compose only |
| `LOYALTY_PROGRAM_FILE` | `/config/program.yaml` | Where the program file is. The service runs without one: a program with no tiers and no rewards |
| `LOYALTY_ENVIRONMENT` | `unspecified` (`local` in Compose) | Name of the deployment, written on every log line |
| `LOYALTY_DEMO_SAMPLE_DATA` | `false` (`true` in Compose) | Whether the sample-data job records its five customers. The job is the same image run with `--spring.profiles.active=seed`; it does nothing while this is false, and the service itself never records sample data |
| `LOYALTY_DEMO_CUSTOMER_LIST` | `false` (`true` in Compose) | Whether `GET /api/v1/customers` lists every customer id. A demonstration aid: anywhere else leave it off, and the route answers `404` |
| `LOYALTY_LIMITS_FUTURE_PURCHASE_TOLERANCE` | `5m` | How far ahead of the service's clock a purchase may be dated before it is refused as being in the future: room for the difference between two machines' clocks. From 0 to 24 hours |
| `LOYALTY_LIMITS_RETRY_AFTER_SECONDS` | `1` | What the `Retry-After` header says when the database is busy or cannot be reached. From 1 to 3600 |
| `LOYALTY_LIMITS_MAX_PURCHASE_AMOUNT`, `LOYALTY_LIMITS_MAX_REQUEST_BYTES` | `1000000.00`, `16384` | The largest purchase accepted, in the program's currency, and the largest request body in bytes |

The four limits are not passed through by `compose.yaml`. To change one in the local stack,
add it to the `environment` of the `app` service there.

## Database settings

| Setting | Value | Where it is set |
|---|---|---|
| Address of the database | None by default: the service refuses to start without it. `jdbc:postgresql://db:5432/loyalty` in the local stack | `LOYALTY_DB_URL` |
| Database and schema | `loyalty` and `loyalty` | `compose.yaml` and the role script |
| Role the service and the sample-data job connect as | `loyalty_app` | `loyalty.db.app-username`. The role script creates this name, so another name needs roles made another way |
| Role the migration job connects as | `loyalty_owner` | `loyalty.db.owner-username`, likewise |
| Connections the service keeps open | 10 | `LOYALTY_DB_POOL_SIZE` |
| Connections each one-shot job keeps open | 2 | Fixed in the two job files |
| How long a request waits for a free connection | 5 seconds | `LOYALTY_DB_CONNECTION_TIMEOUT_MS`, in milliseconds |
| Longest statement, longest wait for a lock, longest idle open transaction | 10, 5 and 30 seconds, for the service's role only | `LOYALTY_DB_STATEMENT_TIMEOUT`, `LOYALTY_DB_LOCK_TIMEOUT`, `LOYALTY_DB_IDLE_IN_TRANSACTION_TIMEOUT`, read by the role script when the database is first created. A value PostgreSQL does not accept stops it being created. Later, by `ALTER ROLE` |
| A database port on this machine | None. `127.0.0.1:15432` when the stack is started with `compose.dev.yaml` | `LOYALTY_DB_PORT`; see [development.md](development.md#run-the-service-outside-its-container) |
| Row values kept out of database error messages | On | `logServerErrorDetail: false` in `application.yaml` |
| The server's own parameters | The image's defaults: 100 connections, 128 MB of shared buffers, no TLS | Nothing sets them; the load run enables `pg_stat_statements` in `compose.perf.yaml` |

These values work together. A request that waits five seconds for another request's lock
on the same customer is refused with `503` and told to retry after
`LOYALTY_LIMITS_RETRY_AFTER_SECONDS`; the pool of 10 is well inside the server's 100
connections.

## Features not built

Planned features have a flag each under `loyalty.features`, all off, and a `TODO(<flag>)` in
the code where the feature would attach; searching the source for `TODO(` lists them, along
with the smaller improvements marked `TODO(FW-nn)` in
[release-readiness.md](release-readiness.md#future-work). A flag
is not a switch for something half-built: the service refuses to start with one on and
nothing behind it.

| Flag | Would do | Where it attaches | Needs first |
|---|---|---|---|
| `authentication` | Check who is calling, and that they may act for the customer addressed | `AccessConfig`: every `/api` request already passes through an `AccessPolicy`. On, the flag requires a policy to be supplied; none is shipped | A decision on the credential; see [security.md](security.md#adding-authentication-later) |
| `rate-limiting` | Limit how often a caller may call | In front of `/api`, beside the access check | Authentication, to know the caller |
| `program-admin-api` | Change tiers, rewards and the earn rate through the API | `ProgramController`, which today only reads | Authentication, and the program held in tables; see [architecture.md](architecture.md#trade-offs) |

Log collection, metrics and alerting are unbuilt in another way: a rule file,
`deploy/monitoring/alert-rules.stub.yaml`, that nothing loads. They belong to the deployment
and have no flag in the service.

## Secrets

Secrets are never environment variables in the Compose stack. They are files, generated by
`scripts/init-local-secrets` (the start command runs it) into the git-ignored `./secrets`
directory and mounted into the containers that need them.

Each secret has one name. The file in `./secrets`, the entry in `compose.yaml` and the file
inside the container (`/run/secrets/<name>`) are called the same, and that is the name of
the setting the application reads. As an environment variable it is the same name in
capitals, with `_` in place of `.` and `-`.

| Secret | Given to | Used for |
|---|---|---|
| `loyalty.db.superuser-password` | database only | First-time initialisation, by PostgreSQL itself |
| `loyalty.db.owner-password` | database, migration job | Applying migrations and the reward catalog, then the job exits |
| `loyalty.db.app-password` | database, sample-data job, service | The least-privilege role the service and the sample-data job connect as |
| `loyalty.logging.customer-ref-key` | service only | Keys the reference that stands in for the customer id in logs; why, in [observability.md](observability.md#following-a-customer-without-logging-who-they-are) |

Each process is handed only what it uses, and refuses to start without it. The one-shot
jobs answer no requests, so they write no customer reference and are not given the key.

The files are readable inside a directory that is closed to other users; the reason is in
[security.md](security.md#file-permissions-on-the-local-secrets).

Outside Compose, supply `LOYALTY_DB_URL` by environment variable, and each secret either as
a variable (`LOYALTY_DB_APP_PASSWORD`, `LOYALTY_LOGGING_CUSTOMER_REF_KEY`) or as a file named
`loyalty.db.app-password` or `loyalty.logging.customer-ref-key` in the directory named by
`LOYALTY_SECRETS_DIR` (default `/run/secrets`). The key must be at least 32 characters. A
missing or invalid setting stops startup with a message naming it.
