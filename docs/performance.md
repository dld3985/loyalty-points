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

**Dataset before the run.** 5,027 customers, 100,058 purchases, 100,055 grants (32,480 already
expired), 78 MB.

**Load.** 16 concurrent callers, 60 seconds, no think time, plain HTTP.

| Measure | Value |
|---|---|
| Requests | 79,575 |
| Errors | 0 |
| Throughput | 1,305 requests/second |
| Response time, median | 4 ms |
| 75th percentile | 6 ms |
| 95th percentile | 70 ms |
| 99th percentile | 77 ms |
| Maximum | 99 ms |

Per-operation percentiles are in Gatling's HTML report under `perf/target/gatling`; they were
not transcribed here.

**Database statements during the run** (service role only, from `pg_stat_statements`):

| Statement | Calls | Mean | Max |
|---|---|---|---|
| Sum of what the customer owes | 79,575 | 0.012 ms | 0.9 ms |
| Read open grants for a customer | 55,740 | 0.061 ms | 21 ms |
| Customer exists | 47,869 | 0.045 ms | 61 ms |
| Lock customer (version update) | 31,706 | 0.077 ms | 61 ms |
| Insert ledger entry | 31,706 | 0.208 ms | 61 ms |
| Insert purchase | 23,835 | 0.265 ms | 61 ms |
| Insert grant | 23,835 | 0.277 ms | 66 ms |
| Create the customer if new | 23,835 | 0.093 ms | 57 ms |
| Insert redemption allocation | 11,740 | 0.175 ms | 57 ms |
| Consume grant points | 11,740 | 0.116 ms | 53 ms |
| Insert redemption | 7,871 | 0.197 ms | 57 ms |

**Query plans.** Every hot query used an index: the open-grants read used the partial index
`point_grant_open_idx` (0.33 ms, 19 rows); customer, purchase-id and idempotency-key lookups
used their unique indexes (0.05 to 0.11 ms). No sequential scans.

**The run before it**, on 2026-12-17, was of an earlier version: before refunds, debt,
tiers and the customer reference in logs. Same machine, same load: 88,449 requests, 0
errors, 1,450 requests/second, median 3 ms, 95th percentile 69 ms, 99th percentile 80 ms.

## Reading the result

- The database is not the constraint at this size: every statement averages under 0.3 ms.
- The gap between the median (4 ms) and the 95th percentile (70 ms) is most likely CPU
  throttling of the service container. Its cgroup counters showed 515 throttled periods out
  of 1,171 since the container started. That is a likely cause, not a proven one: the
  counters include startup, and no run with a higher CPU limit was made to confirm it.
- Throughput is 10 % lower than in the earlier run, and the tail is unchanged. Since then
  every request also sums what the customer owes and computes one keyed hash, and a
  refused request writes one more log line. Whether that is the difference, or two single
  runs on a shared machine simply vary by that much, was not established: neither run was
  repeated.
- The occasional 53 to 66 ms statement maxima are unexplained (checkpoint, lock wait or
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
