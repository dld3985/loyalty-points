-- Plans and timings for the queries the service runs most, against the seeded dataset.
-- Run as the schema owner after perf/sql/seed.sql. Changes nothing (the write is rolled back).
\set ON_ERROR_STOP on
\pset pager off

\echo '=== dataset ==='
SELECT relname AS table_name, n_live_tup AS rows, pg_size_pretty(pg_total_relation_size(relid)) AS total_size
FROM pg_stat_user_tables ORDER BY relname;

\echo '=== balance / redemption read: open, unexpired grants for one customer (PROSPECTIVE mode) ==='
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, remaining_points, earned_at, expires_at
FROM point_grant
WHERE customer_id = 'perf-000042' AND remaining_points > 0 AND expires_at > now();

\echo '=== same read without the expiry predicate (RETROACTIVE mode filters in the service) ==='
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, remaining_points, earned_at, expires_at
FROM point_grant
WHERE customer_id = 'perf-000042' AND remaining_points > 0;

\echo '=== customer existence check ==='
EXPLAIN (ANALYZE, BUFFERS)
SELECT EXISTS (SELECT 1 FROM customer WHERE customer_id = 'perf-000042');

\echo '=== idempotency lookup: purchase by caller id ==='
EXPLAIN (ANALYZE, BUFFERS)
SELECT p.id FROM purchase p LEFT JOIN point_grant g ON g.purchase_ref = p.id
WHERE p.purchase_id = 'perf-seed-42-7';

\echo '=== idempotency lookup: redemption by key ==='
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM redemption WHERE customer_id = 'perf-000042' AND idempotency_key = 'no-such-key';

\echo '=== per-customer lock (rolled back) ==='
BEGIN;
EXPLAIN (ANALYZE, BUFFERS)
UPDATE customer SET version = version + 1 WHERE customer_id = 'perf-000042';
ROLLBACK;
