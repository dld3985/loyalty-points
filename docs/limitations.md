# Limitations

What this is not, in one place. The reasoning behind the design choices is under
[Architecture trade-offs](architecture.md#trade-offs); what was and was not measured is under
[Verified, and not verified](verification.md). Features that are planned and not built each
have a flag, off: [configuration.md](configuration.md#features-not-built).

**Not safe to expose**

- No authentication or authorization. Anyone who can reach the service can act for any
  customer. An extension point exists; no policy is supplied.
- No rate limiting. Nothing proves a purchase or a refund really happened: the caller's
  amount is trusted.
- The Swagger UI page offers every operation to whoever can open it.
- The local stack switches the customer list on: anyone who can reach it can list every
  customer id and then read each customer's whole history.
- The local stack records sample customers. In a real deployment the job is not run and
  the setting stays off; nothing but those two things stands in the way.
- The full list of release blockers is in [security.md](security.md).

**Not operated**

- Nothing collects logs, records metrics or raises alerts. The log is structured for it and
  the alert conditions are written down; both are a stub.
- One PostgreSQL container with a local volume: no replication, no backups, no restore test.
- Local Docker Compose is the only deployment there is. No cloud, no orchestrator, no
  pipeline, no published image.

**Functional**

- One currency per deployment; other currencies are refused, never converted.
- The program is read when the stack starts. Changing a tier, a reward or the earn rate
  means editing the program file and starting again; there is no API to manage it.
- A change to the earn rate or the tiers applies from then on. Points already earned keep
  what they were earned at; a tier is recomputed under the new levels at the next read.
- The words the service itself writes (the activity sentences and the detail of a refusal)
  say "points" and are in English, whatever a program calls its points. A front end should build its own wording from the fields beside them.
- Points that expire leave no event in the ledger; they simply stop counting.
- A tier is a status only. It changes nothing about earning, and its history is not kept.
- A customer exists from their first purchase. There is no customer record beyond an id,
  and nothing can be deleted, by design of the database role; erasure is undecided.
- All changes to one customer's points happen one at a time.
- History is read one customer at a time, newest first. There is no search, no date
  range, no total count, and no view across customers other than the list of ids.
- The journal, read as the activity, has no entry for points that expire, for a purchase
  too small to earn a point, or for debt being paid off. The grants and the debt view show
  those. It is a log kept beside the records, not what balances are worked out from.
- Discontinued rewards and the expiry offerings cannot be read through the API.

**Demo and tooling**

- The example values on the Swagger UI page work once per database, because ids are unique.
- The sample customers are dated from the day the stack first recorded them and age from
  there: in time `sample-ben`'s points expire too. `docker compose down -v` and a start
  makes them afresh. Switching the setting off later does not remove them.
- The Compose project has a fixed name, so two checkouts on one machine drive the same
  stack. Set `COMPOSE_PROJECT_NAME`, and other ports, to run a second one.
- `docker compose up --build` typed by hand restarts the service each time; the start
  command does not.
- The smoke test, the security scans and the load test are Windows PowerShell scripts.
- Only Windows with Docker Desktop is tested. The service runs in a Linux container
  wherever Docker runs, and that was judged enough. The `sh` scripts for Linux and macOS
  (start, secrets) are provided and were last run at an earlier version.
- The shell scripts are recorded as executable in the repository, but a checkout on Windows
  does not keep that. Every command in these pages goes through `sh` or PowerShell, so none
  depends on it.
- The API description is written by hand. A test holds its routes, error codes, answer
  fields and examples to the service; its request shapes, value limits and per-operation
  error tables are not checked by anything.
- No mutation-testing tool is in the build, and no static analysis beyond the style rules.
  Coverage is measured, and enforced only for the unit tests of the rules and the services.

## Left for later

Known, small, and not done in this demonstration. The larger pieces of future work are
listed in [release-readiness.md](release-readiness.md#future-work).

- The timeouts on the service's database role are set when the database is first created.
  Applying them again on every start, from the migration job, would let a running
  deployment change them without `ALTER ROLE`.
- Each one-shot job keeps two database connections; that number is fixed in its settings
  file.
- Nothing tunes the PostgreSQL server; it runs on the image's defaults.
- Running the service outside its container is a documented set of three variables, with
  no script of its own.
- The features that are planned and not built each have a flag and a `TODO`:
  [configuration.md](configuration.md#features-not-built).
