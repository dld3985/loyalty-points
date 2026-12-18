-- Reproducible synthetic dataset for the performance baseline. Run as the schema owner.
-- psql variables: customers (default 5000), per (purchases per customer, default 20).
-- Purchases are spread over the last 540 days, so roughly a third of the grants are already
-- expired: the queries under test have to skip them, as they would in a mature system.
-- Safe to run again: existing rows are left alone.
\set ON_ERROR_STOP on
\if :{?customers} \else \set customers 5000 \endif
\if :{?per} \else \set per 20 \endif

SELECT setseed(0.20261217);

INSERT INTO customer (customer_id, created_at)
SELECT 'perf-' || lpad(c::text, 6, '0'), now() - interval '540 days'
FROM generate_series(1, :customers) c
ON CONFLICT (customer_id) DO NOTHING;

WITH new_purchase AS (
    INSERT INTO purchase (purchase_id, customer_id, amount_minor, currency, recorded_at, points_earned, earn_rule)
    SELECT 'perf-seed-' || c || '-' || n,
           'perf-' || lpad(c::text, 6, '0'),
           amount_minor, 'USD', recorded_at, amount_minor / 100, 'FLOOR_PER_PURCHASE/1-per-USD/v1'
    FROM (SELECT c, n,
                 (100 + floor(random() * 15000))::bigint          AS amount_minor,
                 now() - random() * interval '540 days'            AS recorded_at
          FROM generate_series(1, :customers) c, generate_series(1, :per) n) s
    ON CONFLICT (purchase_id) DO NOTHING
    RETURNING id, customer_id, points_earned, recorded_at
)
INSERT INTO point_grant (customer_id, purchase_ref, points, remaining_points, earned_at, expires_at,
                         policy_code, policy_version, policy_zone, month_end_rule)
SELECT customer_id, id, points_earned, points_earned, recorded_at,
       -- CALENDAR_12M_END_OF_DAY in UTC: start of the day after (earn date + 12 months)
       (date_trunc('day', recorded_at AT TIME ZONE 'UTC') + interval '12 months' + interval '1 day')
           AT TIME ZONE 'UTC',
       'CALENDAR_12M_END_OF_DAY', 1, 'UTC', 'CLAMP'
FROM new_purchase;

INSERT INTO ledger_entry (customer_id, entry_type, points, purchase_ref, created_at)
SELECT g.customer_id, 'EARN', g.points, g.purchase_ref, g.earned_at
FROM point_grant g
JOIN purchase p ON p.id = g.purchase_ref
WHERE p.purchase_id LIKE 'perf-seed-%'
  AND NOT EXISTS (SELECT 1 FROM ledger_entry l WHERE l.purchase_ref = g.purchase_ref AND l.entry_type = 'EARN');

ANALYZE customer, purchase, point_grant, ledger_entry;

SELECT (SELECT count(*) FROM customer)                                   AS customers,
       (SELECT count(*) FROM purchase)                                   AS purchases,
       (SELECT count(*) FROM point_grant)                                AS grants,
       (SELECT count(*) FROM point_grant WHERE expires_at <= now())      AS grants_already_expired,
       pg_size_pretty(pg_database_size(current_database()))              AS database_size;
