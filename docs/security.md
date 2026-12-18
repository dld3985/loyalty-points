# Security

**Status: local development only.** The service has no authentication. Anyone who can reach
it can act for any customer. It must not be exposed beyond the local machine until the
release blockers at the end of this page are closed.

## What is in place

| Area | Control |
|---|---|
| Secrets | The database passwords and the log customer-reference key exist only as files in `./secrets` (git-ignored, randomly generated), each named for the setting it holds and mounted only into the containers that use it. None are in the image, in environment variables, in the repository or in logs. On Linux and macOS the directory is closed to everyone but its owner (`0700`) and the files in it are readable (`0644`); see "File permissions" below |
| Configuration | Layered: defaults in the jar, environment overrides, mounted secret files. Missing or invalid values stop startup with a message naming the setting; values are never printed |
| Database roles | `loyalty_owner` owns the schema and is used only by the one-shot migration job. `loyalty_app` (the running service) can read and insert, update two columns, and nothing else: no delete, truncate, schema change, or edits to the ledger, purchases, refunds, debt, rewards or policies |
| Database timeouts | The service's role has a statement timeout (10 s), a lock timeout (5 s) and an idle-in-transaction timeout (30 s), set by the role script; see [configuration.md](configuration.md#database-settings) |
| SQL | Parameterised statements only (Spring `JdbcClient`); no SQL is built from request data |
| Input | Identifiers match strict patterns; amounts are bounded before any arithmetic; unknown JSON fields are rejected; request bodies are capped at 16 KB whether or not a length is declared |
| Errors | Every failure is an RFC 9457 problem document with a stable code and correlation id, including requests the servlet container refuses before the application runs and failures raised outside Spring MVC. No class names, SQL, stack traces, server banner, or hint of which dependency failed |
| Logs | Structured JSON to stdout. One event per failed request with the code, route template, internal cause and correlation id; stack traces for server faults only. The customer appears only as a keyed reference (HMAC-SHA-256), never as the id. No raw paths, request bodies, secrets, or row values from database errors. Field list and alert conditions: [observability.md](observability.md) |
| Response headers | `nosniff`, frame denial, `default-src 'none'` content policy, no referrer, same-origin resource policy, `no-store`. No CORS allowance |
| Management | Only `/actuator/health` is exposed, without details. The TLS proxy does not publish it at all |
| Container | Runs as uid 10001, read-only root filesystem, all capabilities dropped, no privilege escalation, CPU and memory limits |
| Network | Every published port binds to 127.0.0.1. PostgreSQL has no published port and sits on an internal network. The development overlay, `compose.dev.yaml`, publishes it on 127.0.0.1 for as long as the stack is run with it |
| Swagger UI page | A separate container with no published port, reached through the proxy on `127.0.0.1:18081` together with the API, so the page and the API share an origin and the API still allows no cross-origin caller. Plain HTTP, for demonstrations on this machine. It is told not to send the API description to the public online validator |
| TLS | Caddy terminates TLS on `https://localhost:18443` with a certificate from a per-stack local authority, and sends HSTS |
| Access control seam | Every `/api` request passes through an `AccessPolicy` before the controller. No policy is shipped: while `loyalty.features.authentication` is off the service permits all and logs a warning at startup, and with the flag on and no policy supplied it does not start |
| History views | Read-only and always of one customer, addressed in the route like the balance, so they pass through the same seam with that customer's id. No operation returns more than one customer's records |
| Program and catalog | The program is a file the deployment mounts, read at start and never written. The reward catalog is applied from it by the migration job as the schema owner; the service's role can only read rewards, so no request can add a reward or change a cost |
| Sample data | Five sample customers are recorded by a one-shot job, only where `loyalty.demo.sample-data` is true: false as shipped, true in the local Compose stack. The job uses the service's own database role and operations, so it has no privilege the service lacks and cannot write a row the rules would refuse. It is given that role's password and no other secret. The service itself has no code path that records sample data |
| Customer list | `GET /api/v1/customers` lists every customer id. Served only where `loyalty.demo.customer-list` is true: false as shipped, true in the local Compose stack, with a warning in the log at startup. Where it is off the route answers as one that does not exist |

## Adding authentication later

Provide one Spring bean implementing `com.loyaltypoints.security.AccessPolicy`, and set
`loyalty.features.authentication` to true, which makes a missing policy a failure to start
and not a silent permit-all. The place is marked `TODO(authentication)`. The policy receives
the HTTP method, the route template that matched, the customer id the route addresses, and
read access to request headers, and throws `LoyaltyException` with `UNAUTHENTICATED` or
`FORBIDDEN`. `AccessPolicyIT` (SEC-08) shows a complete example and proves the policy guards
every route. A frontend would sit behind the same proxy and call the API with whatever
credential that policy verifies.

Two routes address no customer, and they are not alike: anyone may read the rewards, but
`/api/v1/customers` lists every customer. A policy must tell them apart by the route, and
the example in SEC-08 does. The simpler course for a real deployment is to leave the list off.

## File permissions on the local secrets

Compose hands a secret file to a container as it is on disk: same owner, same mode. The
service runs as uid 10001 and PostgreSQL as its own user, neither of them the user who
generated the files. With the files private to their owner (`0600`), which is what the
script first did, the stack did not start on Linux: the service failed with
`AccessDeniedException` on its password file. Windows does not show this, because Docker
Desktop presents every shared file as readable.

So the files are `0644` and the directory that holds them is `0700`. Another local user
cannot enter the directory; a process that is let in, or that runs as the owner or as root,
can read every secret. That is acceptable for generated passwords to a database that is not
reachable from outside the machine, and for nothing more. The alternatives (files owned by
the container's uid, which needs root on the host; or secrets held by the Docker engine,
which needs swarm mode) were not taken. A real deployment uses a secret store; see the
release blockers.

## Security acceptance criteria

| ID | Criterion | Test |
|---|---|---|
| SEC-01 | Injection payloads in paths, bodies and headers are treated as data; schema and rows are intact | `HostileInputIT.injectionPayloadsAreInert` |
| SEC-02 | Oversized bodies get `413`; absurd numbers and deep nesting are refused quickly | `HostileInputIT.oversizedAndHostileInputIsRefused` |
| SEC-03 | Unknown fields, wrong types and missing bodies are refused, not ignored | `HostileInputIT.strictRequestParsing` |
| SEC-04 | Every error response is a problem document with a code and correlation id, and reveals no internals or server banner | `ResponseHygieneIT.errorsRevealNoInternals` |
| SEC-05 | Logs are structured and correlated, name the customer only by keyed reference, and are free of secrets and customer ids. A refusal is recorded once, by the service, also when the framework raises it | `LogHygieneIT.logsAreStructuredAndClean`, `aRefusalRaisedByTheFrameworkIsLoggedOnce` |
| SEC-06 | The service's database role cannot alter structure, delete, or rewrite history, including refunds and debt (23 statements tried) | `DatabasePrivilegesIT.applicationRoleIsLeastPrivilege` |
| SEC-07 | Hardening headers on every response | `ResponseHygieneIT.securityHeaders` |
| SEC-08 | A supplied access policy guards every API route, the history views and the customer list included; it can refuse the customer list to a caller it lets read the rewards; a denial is logged as a warning naming the targeted customer by reference | `AccessPolicyIT.accessPolicySeamGuardsEveryRoute` |
| SEC-09 | Only the health endpoint is exposed by management | `ResponseHygieneIT.onlyHealthIsExposed` |
| SEC-10 | A request refused by the servlet container, or a failure that escapes the application, is still a problem document and is logged once. That holds for requests no HTTP client would send (oversized headers, illegal characters in the request line). A failure after the response has started cannot be a problem document: the response is cut short, nothing is appended to it, and it is logged once with the status already sent | `FailuresOutsideTheApplicationIT.failuresOutsideTheApplicationAreAnsweredAndLogged`, `FailuresOutsideTheApplicationIT.requestsNoClientWouldSendAreRefused`, `FailuresOutsideTheApplicationIT.failureAfterTheResponseHasStarted`, `failureInsideAControllerAfterTheResponseHasStarted` (the same, when a controller fails after beginning its answer), `aCallerWhoHangsUpIsNotAServerFault` (recorded once, as a warning) |
| SEC-11 | A database error is logged with its SQLSTATE and stack trace, without the row values PostgreSQL attaches to it | `LogHygieneIT.databaseErrorDetailStaysOutOfLogsAndResponses` |

## Scans

Run with `scripts/security-scan.ps1`; output goes to `reports/security` (git-ignored).
The table is from 2026-12-17 and the last run from 2026-12-18. A result describes that day's
image and vulnerability data only.

| Scan | Tool | Result |
|---|---|---|
| Java libraries in the image | Trivy 0.77.0 | 0 known vulnerabilities across the application and 22 bundled libraries |
| Operating-system packages in the image | Trivy 0.77.0 | First scan: 45 (16 high, 0 critical), all with fixes published. After adding `apk upgrade` to the image build: 0 |
| Secrets in the working tree | Trivy 0.77.0 | None found. Positive control: a planted fake token in a scratch directory was detected |
| Dockerfile / Compose misconfiguration | Trivy 0.77.0 | First scan: 1 low (no `HEALTHCHECK`). Fixed: 27 of 27 checks pass |
| Running API, active scan | OWASP ZAP (stable image) | First run: 119 rule checks passed, 0 failed, 1 warning (missing `Cross-Origin-Resource-Policy`). Header added and covered by SEC-07; rescan: 120 passed, 0 failed, 0 warnings |

The scans were run again after each substantial change: error handling and logging; refunds
and tiers; the handling of a failure after the response has
started; the history views and the customer list; the API model and the sample-data job;
the program as configuration. Each run was against the rebuilt image, and each ended with
the results in the table and no `5xx` line in the service's log during the active scan.
One did not start that way: when the history views were added the active scan reported one
warning, 16 server errors, described under "Found by the active scan" below. The active
scan imported 12 URLs at first, 21 with the history views, and 20 since a duplicate view
of the journal was removed.

The last run was on 2026-12-18, on the code as committed, after the last corrections to
error handling below and the removal of that view:
0 known vulnerabilities in the operating-system packages, the application or its bundled
libraries (24 scan targets); nothing reported by the tree scan; ZAP 120 passed, 0 failed,
0 warnings over 20 URLs; no `5xx` line.

The scanner sends the example values from the API description; where an operation offers
several to choose from, the first. `scripts/security-scan.ps1` gives it ids of its own, so
the examples stay unused for the Swagger UI page.
The Swagger UI image itself (`swaggerapi/swagger-ui:v5.17.14`) was not scanned.

What the tests themselves found and fixed during the build: a default framework error body
on `GET /error`, an endpoint index at `/actuator`, a late and unclear failure when the
database password was missing, and a bean clash that would have broken a deployer-supplied
access policy.

Found and fixed in the error-handling review that followed:

- Requests the servlet container refused (encoded NUL or slash in the path, illegal
  characters, oversized headers) got the container's HTML page: no code, no correlation id,
  no hardening headers, and no log line. SEC-04 passed because it checked only the status
  and the absence of internals; it now checks the whole contract.
- A lock wait that timed out was answered `500 INTERNAL_ERROR` instead of `503`: the
  framework does not classify PostgreSQL's `55P03`. Database faults are now recognised by
  SQLSTATE.
- A connection killed mid-request was also a `500`: the rollback fails too, and the
  framework reports that instead of the original failure.
- PostgreSQL's error detail, which carries row values, would have reached the log in a
  stack trace on any constraint violation.

Found and fixed when the two deferred tests were written, and when the stack was first
started on Linux:

- A failure after the response had started was logged three times, and the access log
  recorded a status the caller never received. The servlet container re-enters the
  application to render an error page in that case; the page's output was then appended to
  the half-sent response. It is now logged once, with the status already sent, and nothing
  is appended.
- The local secret files could not be read by the containers on Linux (above).
- The database's role script changed the settings of the shell that runs it when it was
  sourced rather than executed, which is what happens when the file is not marked
  executable.

Found by the active scan when the history views were added, and fixed:

- A query string the server cannot parse (`?=&before=10`) was answered `500 INTERNAL_ERROR`
  on every route that reads a query parameter, with an ERROR in the log: 16 such responses
  in one scan. The container rejects such a query only when a parameter is first read, by
  which time the request is inside the application, and the catch-all handler took it for
  a defect. No route read query parameters before, so the path had never run. It is now
  `400 MALFORMED_REQUEST`, and two tests send such a request.

Found in a last review of logging, error checking and response handling, and fixed. Two
were found by reading the code and confirmed by a test written first; one by sending 28
kinds of failing request to the running service and holding each answer to its log lines:

- A controller that failed after it had begun its answer was logged three times: as an
  error with status 500, which the caller never received, by the framework, and only then
  correctly. It is now handled like any other failure after the response has started.
- A caller who hung up was recorded as a server fault at ERROR. It is now a warning with
  the cause `client_disconnected`. A database failure is still recognised first, so a
  broken connection to the database is not mistaken for one.
- A request with an unsupported method was logged twice, once by the service and once by
  the framework at WARN. The framework's line is switched off.

## Release blockers before any exposure beyond localhost

- **Authentication and authorization.** Not implemented. Highest priority. Flag
  `loyalty.features.authentication`, off.
- **Rate limiting and abuse controls.** None. Any caller can create customers and purchases.
  Flag `loyalty.features.rate-limiting`, off.
- **TLS between service and database, and proxy to service.** Plain inside the stack network.
- **Real secret management and rotation.** Files on disk are a local stand-in for a vault. Rotating the log customer-reference key breaks the link between a customer's earlier and later log lines, and no procedure exists.
- **Purchase authenticity.** The service trusts the caller's amount; nothing proves a purchase happened. The same holds for refunds: nothing proves money was returned.
- **The Swagger UI page.** A demonstration aid. It must not be published: it offers every operation to whoever can open it, and there is no authentication behind it.
- **Sample data.** The `seed` job must not be run and `LOYALTY_DEMO_SAMPLE_DATA` must be false, which is the service's default; the Compose file sets it true. Sample customers are real rows: once recorded, only removing them from the database removes them, and the service's role cannot delete.
- **The customer list.** `LOYALTY_DEMO_CUSTOMER_LIST` must be false, which is the service's default; the Compose file sets it true. With it on and no authentication, anyone who can reach the service can enumerate every customer and read each one's purchases, redemptions and refunds.
- **History without authentication.** The history views return a customer's whole purchase history to whoever names their id. They are safe only behind an access policy.
- **Image provenance.** Base images are referenced by tag, not digest; no signing, no SBOM.
- **Operations.** No backups or restore test. Logs are written in a form that can be alerted on ([observability.md](observability.md)), but nothing collects them: no log shipping, metrics, deployed alert or retention.
- **Independent review.** No penetration test or threat-model review by a second party.
- **Data protection.** Customer ids and purchase history are personal data; retention and erasure are undefined, and the append-only ledger makes erasure a design question.
