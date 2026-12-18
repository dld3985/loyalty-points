# Performance baseline

One measured run, to have a number before anyone proposes a target. **No pass/fail threshold
is set, and none was met or missed.**

## Method

Run with `scripts/perf.ps1` (parameters: users, duration, customers, purchases per customer).

1. Start the Compose stack with `compose.perf.yaml`, which enables `pg_stat_statements`.
2. Seed a reproducible synthetic dataset with `perf/sql/seed.sql` (fixed random seed):
   customers with purchases spread over the previous 540 days, so about a third of the
   grants are already expired and every read has expired rows to skip.
3. Reset statement statistics, then run the Gatling simulation
   `perf/src/test/java/perf/LoyaltyBaselineSimulation.java`: a fixed number of concurrent
   callers, each looping with no think time over 60 % balance reads, 30 % purchases and
   10 % redemptions against random seeded customers.
4. Capture Gatling's summary, per-statement database timings, query plans
   (`perf/sql/explain.sql`) and the environment into `reports/perf` (git-ignored).

A refused redemption (`409 INSUFFICIENT_POINTS`) is a correct answer and is counted as success.
The load generator targets only this stack, on loopback.

## Result: 2026-12-18

On the code as delivered, against a stack rebuilt from an empty database.

**Environment.** AMD Ryzen 9 5950X (32 logical CPUs), 63.9 GB RAM, Windows, Docker Desktop
29.5.2 (VM: 24 CPUs, 47 GB). Service container limited to 2 CPUs / 768 MB, Java 21 runtime;
PostgreSQL 17 limited to 2 CPUs / 1 GB, default settings. Load generator on the same host.

**Dataset before the run.** 5,005 customers, 100,013 purchases, 100,013 grants (32,438 already
expired), 78 MB.

**Load.** 16 concurrent callers, 60 seconds, no think time, plain HTTP.

| Measure | Value |
|---|---|
| Requests | 59,593 |
| Errors | 0 |
| Throughput | 977 requests/second |
| Response time, median | 5 ms |
| 75th percentile | 7 ms |
| 95th percentile | 76 ms |
| 99th percentile | 88 ms |
| Maximum | 281 ms |

Per-operation percentiles are in Gatling's HTML report under `perf/target/gatling`; they were
not transcribed here.

**Database statements during the run** (service role only, from `pg_stat_statements`):

| Statement | Calls | Mean | Max |
|---|---|---|---|
| Sum of what the customer owes | 59,593 | 0.012 ms | 1.0 ms |
| Read open grants for a customer | 41,777 | 0.061 ms | 28 ms |
| Customer exists | 35,933 | 0.042 ms | 1.6 ms |
| Set the isolation of a balance read, and restore it | 35,933 each | 0.004 ms | 1.1 ms |
| Lock customer (version update) | 23,660 | 0.075 ms | 3.6 ms |
| Insert ledger entry | 23,660 | 0.200 ms | 49 ms |
| Insert purchase | 17,816 | 0.263 ms | 60 ms |
| Insert grant | 17,816 | 0.258 ms | 3.9 ms |
| Create the customer if new | 17,816 | 0.100 ms | 78 ms |
| Insert redemption allocation | 8,620 | 0.167 ms | 60 ms |
| Consume grant points | 8,620 | 0.106 ms | 1.3 ms |
| Insert redemption | 5,844 | 0.171 ms | 3.3 ms |

**Query plans.** Every hot query used an index: the open-grants read used the partial index
`point_grant_open_idx` (0.15 to 0.24 ms, 18 to 24 rows); customer, purchase-id and
idempotency-key lookups used their unique indexes (0.04 to 0.06 ms). No sequential scans.

## What reading the balance from one snapshot costs

A balance read asks two questions of the database, and takes both answers from one
snapshot so that a refund committing between them cannot produce a balance the customer
never had ([architecture.md](architecture.md#trade-offs)). That adds two round trips to
each read, to set the isolation and to restore it. Two runs were made minutes apart, on
the same machine, each on a stack rebuilt from nothing, differing only in that setting:

| Measure | Default isolation | One snapshot, as delivered |
|---|---|---|
| Requests | 65,179 | 59,593 |
| Throughput | 1,069 requests/second | 977 requests/second |
| Response time, median | 5 ms | 5 ms |
| 75th percentile | 7 ms | 7 ms |
| 95th percentile | 76 ms | 76 ms |
| 99th percentile | 87 ms | 88 ms |
| Maximum | 272 ms | 281 ms |

About 9 % fewer requests in the same time, and no difference in response-time percentiles.
One run each: how much two runs of the same code differ was not measured. The load is 60 %
balance reads, so this is close to the most the setting can cost. Reading both answers in
one query would cost nothing; it is `FW-01` in
[release-readiness.md](release-readiness.md#future-work).

## Earlier runs

Same machine, same load, same size of dataset.

| When | Code | Requests | Throughput | Median | 95th | 99th |
|---|---|---|---|---|---|---|
| 2026-12-17 | Before refunds, debt, tiers and the customer reference in logs | 88,449 | 1,450/s | 3 ms | 69 ms | 80 ms |
| 2026-12-18, morning | Before the command-line client was removed and the packages reorganised | 79,575 | 1,305/s | 4 ms | 70 ms | 77 ms |
| 2026-12-18, afternoon | As delivered, with the balance read at the default isolation | 65,179 | 1,069/s | 5 ms | 76 ms | 87 ms |
| 2026-12-18, afternoon | As delivered | 59,593 | 977/s | 5 ms | 76 ms | 88 ms |

No run had an error.

## Reading the result

- The database is not the constraint at this size: every statement averages under 0.3 ms.
- The gap between the median (5 ms) and the 95th percentile (76 ms) is most likely CPU
  throttling of the service container, which is limited to 2 CPUs. On the morning's run
  its cgroup counters showed 515 throttled periods out of 1,171 since the container
  started. That is a likely cause, not a proven one: the counters include startup, they
  were not read again in the afternoon, and no run with a higher CPU limit was made.
- **Single runs on this machine cannot be compared hours apart.** Between the morning and
  the afternoon the code on these paths hardly changed, yet throughput fell from 1,305 to
  1,069 requests a second before the snapshot was added. The machine is shared with other
  work. Only the two afternoon runs, made back to back, say anything about a change.
- The occasional 49 to 78 ms statement maxima are unexplained (checkpoint, lock wait or
  scheduling are all possible).

## Limits of this baseline

- One run, 60 seconds, one machine, no warm-up phase, no repeat to show variance.
- The mix is balance reads, purchases and redemptions. Refunds, tier reads, the program
  operation and the history views were not under load.
- The history views' query plans were read once against 100,000 seeded grants, for a customer with 20 records: purchases,
  grants, journal, redemptions and the customer list each used an index and ran in under a
  millisecond in the database. The grants view first read the whole table (13 ms, 99,983 rows
  discarded); an index was added (now part of the baseline schema) and the same query then took 0.6 ms. A customer
  with thousands of records, and many readers at once, were not tried.
- The load generator shared the host with the stack.
- 100,000 grants is small. Behaviour at millions of rows, or with one customer holding
  thousands of open grants, was not measured.
- Not measured: the TLS path, sustained load, connection-pool exhaustion, database failover,
  memory growth over time, or contention with many concurrent requests for the same customer.
