-- The schema. Runs as the schema owner. The application role receives only the privileges
-- listed at the bottom: it can read and append, never alter structure or rewrite history.
-- Nothing here belongs to one company: a program's rewards and tiers come from its
-- configuration, and the expiry offerings in V2 are generic.

CREATE TABLE customer (
    customer_id text PRIMARY KEY CHECK (customer_id ~ '^[A-Za-z0-9._-]{1,64}$'),
    -- Incremented by every points mutation; the row lock taken by that update serialises
    -- concurrent changes for one customer.
    version     bigint      NOT NULL DEFAULT 0,
    created_at  timestamptz NOT NULL
);

-- Data-driven expiry offerings. A deployment picks one as its default in configuration.
CREATE TABLE expiry_policy (
    code          text    PRIMARY KEY,
    version       integer NOT NULL CHECK (version > 0),
    period_unit   text    NOT NULL CHECK (period_unit IN ('MONTHS', 'DAYS')),
    period_amount integer NOT NULL CHECK (period_amount > 0),
    boundary      text    NOT NULL CHECK (boundary IN ('INSTANT', 'END_OF_DAY')),
    active        boolean NOT NULL DEFAULT true,
    description   text    NOT NULL
);

CREATE TABLE purchase (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- The caller's purchase id doubles as the idempotency key for earning.
    purchase_id   text        NOT NULL UNIQUE CHECK (purchase_id ~ '^[A-Za-z0-9._:-]{1,100}$'),
    customer_id   text        NOT NULL REFERENCES customer (customer_id),
    amount_minor  bigint      NOT NULL CHECK (amount_minor > 0),
    currency      char(3)     NOT NULL,
    occurred_at   timestamptz,           -- caller-supplied, audit only
    recorded_at   timestamptz NOT NULL,  -- server time; starts the expiry clock
    points_earned bigint      NOT NULL CHECK (points_earned >= 0),
    earn_rule     text        NOT NULL   -- the rounding rule applied, for audit
);
CREATE INDEX purchase_customer_idx ON purchase (customer_id, recorded_at);

-- One grant of points per earning purchase. remaining_points is the only mutable column.
CREATE TABLE point_grant (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id      text        NOT NULL REFERENCES customer (customer_id),
    purchase_ref     bigint      NOT NULL UNIQUE REFERENCES purchase (id),
    points           bigint      NOT NULL CHECK (points > 0),
    remaining_points bigint      NOT NULL CHECK (remaining_points >= 0 AND remaining_points <= points),
    earned_at        timestamptz NOT NULL,
    expires_at       timestamptz NOT NULL CHECK (expires_at > earned_at),  -- exclusive bound
    -- Snapshot of the policy in force when the points were earned.
    policy_code      text        NOT NULL REFERENCES expiry_policy (code),
    policy_version   integer     NOT NULL,
    policy_zone      text        NOT NULL,
    month_end_rule   text        NOT NULL CHECK (month_end_rule IN ('CLAMP', 'ROLL_FORWARD'))
);
-- Serves "what can this customer spend, soonest-expiring first".
CREATE INDEX point_grant_open_idx ON point_grant (customer_id, expires_at) WHERE remaining_points > 0;
-- Serves the history of a customer's grants, spent and expired ones included.
CREATE INDEX point_grant_customer_idx ON point_grant (customer_id, id);

-- The catalog. Its rows come from the program's configuration, applied by the migration job;
-- a reward that is dropped from the configuration is made inactive, never deleted, because
-- redemptions refer to it.
CREATE TABLE reward (
    code        text    PRIMARY KEY CHECK (code ~ '^[a-z0-9-]{1,64}$'),
    name        text    NOT NULL,
    cost_points bigint  NOT NULL CHECK (cost_points > 0),
    active      boolean NOT NULL DEFAULT true
);

CREATE TABLE redemption (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id     text        NOT NULL REFERENCES customer (customer_id),
    reward_code     text        NOT NULL REFERENCES reward (code),
    points_spent    bigint      NOT NULL CHECK (points_spent > 0),
    idempotency_key text        NOT NULL,
    created_at      timestamptz NOT NULL,
    UNIQUE (customer_id, idempotency_key)
);

-- Which grants each redemption consumed: makes every balance explainable.
CREATE TABLE redemption_allocation (
    redemption_id bigint NOT NULL REFERENCES redemption (id),
    grant_id      bigint NOT NULL REFERENCES point_grant (id),
    points        bigint NOT NULL CHECK (points > 0),
    PRIMARY KEY (redemption_id, grant_id)
);
CREATE INDEX redemption_allocation_grant_idx ON redemption_allocation (grant_id);

-- One row per refund of (part of) a purchase. Like a purchase, it is never changed afterwards.
CREATE TABLE refund (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- The caller's refund id doubles as the idempotency key.
    refund_id            text        NOT NULL UNIQUE CHECK (refund_id ~ '^[A-Za-z0-9._:-]{1,100}$'),
    customer_id          text        NOT NULL REFERENCES customer (customer_id),
    purchase_ref         bigint      NOT NULL REFERENCES purchase (id),
    amount_minor         bigint      NOT NULL CHECK (amount_minor > 0),
    -- Points the purchase stopped being worth, and where they were found.
    points_reversed      bigint      NOT NULL CHECK (points_reversed >= 0),
    points_from_purchase bigint      NOT NULL CHECK (points_from_purchase >= 0),  -- its own unspent, unexpired points
    points_expired       bigint      NOT NULL CHECK (points_expired >= 0),        -- its own points, already expired unused
    points_from_other    bigint      NOT NULL CHECK (points_from_other >= 0),     -- the customer's other available points
    points_to_debt       bigint      NOT NULL CHECK (points_to_debt >= 0),        -- still owed
    created_at           timestamptz NOT NULL,
    CHECK (points_reversed = points_from_purchase + points_expired + points_from_other + points_to_debt)
);
CREATE INDEX refund_purchase_idx ON refund (purchase_ref);
CREATE INDEX refund_customer_idx ON refund (customer_id);

-- Which grants each refund took points from: keeps every balance explainable grant by grant.
CREATE TABLE refund_allocation (
    refund_ref bigint NOT NULL REFERENCES refund (id),
    grant_id   bigint NOT NULL REFERENCES point_grant (id),
    points     bigint NOT NULL CHECK (points > 0),
    PRIMARY KEY (refund_ref, grant_id)
);
CREATE INDEX refund_allocation_grant_idx ON refund_allocation (grant_id);

-- Append-only record of what a customer owes. A refund that cannot be covered adds to it;
-- points earned later pay it off. What is owed now is the sum for the customer.
CREATE TABLE debt_entry (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id text        NOT NULL REFERENCES customer (customer_id),
    points      bigint      NOT NULL CHECK (points <> 0),
    refund_ref  bigint      REFERENCES refund (id),       -- the refund that created the debt
    grant_ref   bigint      REFERENCES point_grant (id),  -- the points that paid some of it off
    created_at  timestamptz NOT NULL,
    CHECK ((points > 0 AND refund_ref IS NOT NULL AND grant_ref IS NULL)
        OR (points < 0 AND grant_ref IS NOT NULL AND refund_ref IS NULL))
);
CREATE INDEX debt_entry_customer_idx ON debt_entry (customer_id);
CREATE INDEX debt_entry_grant_idx ON debt_entry (grant_ref) WHERE grant_ref IS NOT NULL;

-- Append-only signed journal. EXPIRE and ADJUST are reserved.
CREATE TABLE ledger_entry (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id    text        NOT NULL REFERENCES customer (customer_id),
    entry_type     text        NOT NULL CHECK (entry_type IN ('EARN', 'REDEEM', 'REFUND', 'EXPIRE', 'ADJUST')),
    points         bigint      NOT NULL CHECK (points <> 0),
    purchase_ref   bigint      REFERENCES purchase (id),
    redemption_ref bigint      REFERENCES redemption (id),
    refund_ref     bigint      REFERENCES refund (id),
    created_at     timestamptz NOT NULL,
    CHECK (entry_type <> 'EARN' OR (points > 0 AND purchase_ref IS NOT NULL)),
    CHECK (entry_type <> 'REDEEM' OR (points < 0 AND redemption_ref IS NOT NULL)),
    CHECK (entry_type <> 'REFUND' OR (points < 0 AND refund_ref IS NOT NULL AND purchase_ref IS NOT NULL))
);
CREATE INDEX ledger_entry_customer_idx ON ledger_entry (customer_id, id);

-- Least privilege for the application role: no DELETE, no TRUNCATE, no DDL anywhere, and
-- no write at all to the catalog or the expiry offerings.
GRANT SELECT, INSERT                   ON customer              TO ${app_role};
GRANT UPDATE (version)                 ON customer              TO ${app_role};
GRANT SELECT                           ON expiry_policy         TO ${app_role};
GRANT SELECT, INSERT                   ON purchase              TO ${app_role};
GRANT SELECT, INSERT                   ON point_grant           TO ${app_role};
GRANT UPDATE (remaining_points)        ON point_grant           TO ${app_role};
GRANT SELECT                           ON reward                TO ${app_role};
GRANT SELECT, INSERT                   ON redemption            TO ${app_role};
GRANT SELECT, INSERT                   ON redemption_allocation TO ${app_role};
GRANT SELECT, INSERT                   ON refund                TO ${app_role};
GRANT SELECT, INSERT                   ON refund_allocation     TO ${app_role};
GRANT SELECT, INSERT                   ON debt_entry            TO ${app_role};
GRANT SELECT, INSERT                   ON ledger_entry          TO ${app_role};
