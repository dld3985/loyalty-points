# Verified, and not verified

Everything below was measured on 2026-12-17 and 18, on one machine: Windows 11, Docker
Desktop, JDK 25. On 2026-12-18 the full build, the stack, the smoke test, the
acceptance tests against the stack and the security scans were run again on the code as
delivered, the last time after the balance read was put on one snapshot. The load
baseline was taken again on that code.

## What was run

| Check | Result |
|---|---|
| `mvnw verify`: format, style, layering, all tests, coverage floors | 264 pass, 0 skipped; floors met |
| How much of the code the tests run | Measured; by package in [testing-strategy.md](testing-strategy.md#coverage) |
| Start command brings the stack up healthy, from an empty database | Yes (about 30 s) |
| Start command a second time replaces nothing | Yes (about 10 s) |
| Swagger UI page and API answer | Yes |
| Browser opened by the start command | Ran without error; see below |
| Walkthrough from the browser's developer console | Yes: every call answered as [demo.md](demo.md#from-the-browsers-developer-console) says; see below |
| Smoke test against the stack, the TLS endpoint included | Passes |
| Acceptance suite against the stack | 24 pass, 4 skipped (they must move the clock) |
| History views and customer list | Yes: tests, Swagger UI page, developer console |
| Data survives `docker compose down` and a start | Yes |
| [data-model.md](data-model.md) against the database of the running stack | Agrees. By script: every table, column, type, optional column, key, reference, index and privilege, 514 comparisons; five errors planted in a copy were each caught. By reading: the patterns and ranges |
| The journal against the purchases, redemptions and refunds | Agrees: it is exactly what they would rebuild. Checked by the tests after every sequence they record, and in the running stack for the sample customers (23 entries) |
| Security scans: image, working tree, running API | Nothing found; [security.md](security.md#scans) |
| Load baseline: 16 callers for 60 seconds, on the code as delivered | No errors; the numbers are in [performance.md](performance.md) |
| Every release checkpoint, with its state | [release-readiness.md](release-readiness.md) |

**Other hosts.** The service runs in a Linux container, so what is deployed is the same
wherever Docker runs, and that was judged enough: no host but this one is tested. The `sh`
scripts for Linux and macOS (start, secrets) are provided. They were run in an Ubuntu
container at an earlier version, which found defects that were then fixed: secret files
the containers could not read, the role script changing the settings of the shell that
runs it, and a service restarted on every start. Since then only the secrets script has been run under Linux, after its files
were renamed.

**The browser.** The start command was run to the end with the browser enabled on Windows
and returned without error. Whether a window appeared was not observed by the one running
it. On Linux and macOS the opener (`xdg-open`, `open`) was never run.

## Verified in detail

- The image builds with JDK 21 and runs on a Java 21 runtime; the Compose stack starts
  healthy on an empty database, which the migration job builds from the baseline schema;
  the smoke test passes, including the TLS endpoint.
- The Swagger UI page, in a browser: every operation run with *Execute* in the order of
  the walkthrough in [demo.md](demo.md), ending in the debt and the refused redemption it
  describes. The page's calls went to its own origin, and the API offers no cross-origin
  header. That run was before the program operation and the renames. On the page as it is
  now, the program, the rewards, the grants and the tier were run by browser automation
  for the sample customers; the other operations were not run from it again.
- Choosing a reward and a key on that page. By browser automation: a reward and a key were
  picked from the two *Examples* lists of the redemption, and the request carried both and
  was answered `201`; the discontinued reward was picked and was refused,
  `409 REWARD_UNAVAILABLE`. Untouched, the lists still send what the walkthrough expects.
  Not looked at by a person.
- The developer-console walkthrough in [demo.md](demo.md#from-the-browsers-developer-console): the helper
  and each call were run in the Swagger UI page by browser automation, which evaluates
  them in the page as the console does. The purchase, balance, tier, redemption, refund
  into debt, the refused redemption (`409`, with its correlation id), the replayed
  purchase, the history views and the customer list all answered as that page says, and
  the correlation id printed for the refusal found the request in the service's log.
- The history views and the customer list, on the deployed stack: each view read after a
  purchase, a redemption, a refund into debt and a purchase that repaid it; the activity, the grants and the customer list run with *Execute* from the
  Swagger UI page by browser automation. The customer list setting binds from its
  environment variable, and the warning is in the deployed log.
- The history queries against 100,000 seeded grants: each uses an index and took under a
  millisecond in the database. The first measurement found the grants view reading the whole
  table (13 ms); an index was added and the measurement repeated.
- The sample customers on the deployed stack: a start on an empty database recorded all
  five; a second start recorded nothing more and did not restart the service; each
  customer's balance, tier, grants and debt read back as described in [demo.md](demo.md).
- The layering rules and the API boundary: seventeen deliberate violations were planted,
  one at a time (an import across a layer, an operation returning a service type, a model
  field the description lacks), and each failed the build or a test.
- Each process holds only the secrets it uses. On the deployed stack the sample-data job's
  container was given the application role's password and nothing else, and recorded the
  five customers; the service's was given that password and the log key. The test that
  runs the job without the key failed before the change and passes after it.
- The customer reference in the log, after the key file was renamed: computed from the key
  for `sample-ava` with the command in [observability.md](observability.md), it equals
  the logged value, and the id itself is nowhere in the service's log.
- A feature that is not built cannot be switched on: a test starts the service with each
  flag on, and it refuses each time.
- The coverage gate. With the floor for the services set above what the unit tests reach,
  `verify` failed and named the package; at the floor that is set, it passes.
- The two settings that used to be numbers in the code. A throwaway container given a bad
  value for each by environment variable refused to start and named the setting; the tests
  run with a `Retry-After` that is not the default and receive it.
- After the names used in log lines were gathered into one class, a line from the deployed
  service still carried the same field names and event.
- The timeouts on the service's database role, now settable. A throwaway database created
  with other values carried them on the role; a value PostgreSQL does not accept stopped
  the database being created; and the stack's own database, created with nothing set,
  carries the defaults (10, 5 and 30 seconds).
- The service run outside its container. With the development overlay the database was
  reachable on 127.0.0.1:15432; the service started with `mvnw spring-boot:run` and the
  three variables in [development.md](development.md#run-the-service-outside-its-container)
  read the sample customers and gave the answers the containerised service gave. Started
  again without the overlay, the stack published no database port.
- The packages after they were reorganised (`repository`; `api.http` apart from the
  controllers). The full build passed, three forbidden imports across the new lines were
  each refused, and the deployed service answered a request and a refusal as before, the
  refusal with its problem document, correlation id and log line.
- A last sweep of the running service: 28 kinds of failing request, from an unknown route
  to headers the container refuses. Each was answered with the expected status and code,
  as a problem document whose correlation id matched the header, with the hardening
  headers and no internal detail. Each was logged once, at the level of a refusal, with
  the same code and status; nothing was logged at ERROR; and no customer id, path, key or
  body content was in the log. No customer was created by any of them. The sweep was run
  before the duplicate view of the journal was removed, and not repeated after.
- That a balance read shows one moment. One customer was refunded into debt and repaid,
  over and over, while eight callers read the balance. Before the fix, 320 of 34,350 reads
  showed 50 points available and 50 owed at once, which the customer never had. After it,
  on the redeployed service, 0 of 24,908. A test holds it
  (`aBalanceReadDuringARefundSeesOneMoment`); it failed before the fix.
- Shared components and transactions, by reading every class: no component declares a
  scope other than the default or is created by hand; each write is one transaction under
  the customer's lock; no other read depends on two queries agreeing. What was found and
  left is in [release-readiness.md](release-readiness.md#future-work).
- The removal of that view (`GET .../ledger`). The route now answers `404 NOT_FOUND` like
  any route that does not exist, the activity answers as before, and the API description
  the Swagger UI page serves lists 14 operations.
- The three defects that review found, each now held by a test; see
  [security.md](security.md#scans).
- The service under other programs than the example: a second program file with other
  tier names, a tier every customer holds and another earn rate; no program file at all;
  and the migration job making the catalog follow a changed program and back. Three
  deliberate defects were tried against those tests and each was caught.
- State outlives the stack: a customer created from the Swagger UI page with typed-in
  values had the same balance and tier after `docker compose down` and `up`, and the next
  redemption carried on from there.
- The API description passes an OpenAPI linter (Redocly, recommended rules) with no errors
  and two warnings left on purpose: no licence is declared, and the servers are local.
- Scans on the current image: no known vulnerabilities in the image, no secrets in the
  tree, ZAP active scan with no failures or warnings, the history routes included. The
  first scan of those routes found a defect (a query string that cannot be parsed was
  answered `500`), which was fixed and the scan repeated. Details in
  [security.md](security.md).
- The two failure paths that had been left as stubs now have tests, each run six times in a
  row without a failure: a failure after the response has started, and requests no HTTP
  client would send (oversized headers, a malformed request line). Writing them exposed
  three defects in the first of those paths, fixed: the access log recorded the wrong
  status, the failure was logged three times, and the error page was appended to the broken
  response.
- With the database container stopped, requests return `503` with `Retry-After` and are
  logged as `database_unreachable`; once the database was started again the second request
  succeeded, without a restart of the service.
- The deployed log: every line is JSON; a search for the customer ids used, raw request
  paths, the database password and the reference key finds none; and the customer reference
  on a line matches one computed independently from the key.

## Not verified

- Any host but the one above: Linux, macOS, WSL, ARM processors, and any cloud or
  orchestrator.
- A first start from an empty Docker cache, and a start with no network.
- The deployed stack under any program but the example. Other programs were run by the
  tests only. The sample-data job skipping a customer whose story no longer fits a
  program was never seen to happen.
- A migration applied to a database that already holds data. It was done once with an
  earlier schema; the migrations have since been merged into one baseline, applied only
  to an empty database.
- A slow network to the database, a partial outage or a failover. Only a lock held too long,
  refused logins and a stopped container were tried.
- Any log pipeline: nothing collects, stores or alerts on the logs. The alert conditions in
  [observability.md](observability.md) and the rule file beside the deployment
  are a stub and have never been run.
- Performance of refunds, tier reads, the program operation and the history views: the
  load mix is balance reads, purchases and redemptions. Of the history views only the
  query plans were read, for a customer with 20 records.
- The Swagger UI page in any browser but the one it was tried in.
- A caller really hanging up. The test raises the exception a broken connection produces;
  no connection was dropped part-way through an answer.
- That [data-model.md](data-model.md) stays in step with the schema. It was compared once,
  by a script that is not in the repository; no test holds it.
- The service started from an IDE. It was started from a terminal with the same variables.
- The developer-console walkthrough typed or pasted into a console by hand, and the
  "allow pasting" prompt some browsers show. Automation ran the same code in the page.
- That the API description's request shapes, value limits and per-operation error tables
  match the service.
- Load beyond one short run; data volumes beyond about 126,000 grants.
- Anything about authentication, because there is none.
- The claim that tests would catch every defect. Deliberate defects were planted by hand and
  each was caught; they are listed in
  [testing-strategy.md](testing-strategy.md#checking-that-the-tests-can-fail). No
  mutation-testing tool was run, and coverage shows only which lines ran.
