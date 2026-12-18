package com.loyaltypoints.repository;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/**
 * What kind of trouble the database is in, read from a failure. Knowing a PostgreSQL state
 * from a driver exception is this layer's knowledge; what to tell the caller about it is not.
 *
 * <p>Decided from the SQLSTATE first, because how the framework classifies a given state has
 * changed between releases.
 */
public enum DatabaseFault {
    /** Lock wait, statement timeout, deadlock or serialization failure: contention, expected to pass. */
    BUSY,
    /** No connection could be had, or the server went away: an outage until proven otherwise. */
    UNREACHABLE;

    private static final Set<String> CONTENTION_STATES = Set.of("55P03", "57014", "40001", "40P01");

    /** Empty when the failure is not the database's: a defect, to be reported as one. */
    public static Optional<DatabaseFault> of(Throwable failure) {
        String state = sqlState(failure);
        if (state != null && CONTENTION_STATES.contains(state)) {
            return Optional.of(BUSY);
        }
        // Class 08 connection failure, 53 out of resources, 57 operator intervention.
        if (state != null && (state.startsWith("08") || state.startsWith("53") || state.startsWith("57"))) {
            return Optional.of(UNREACHABLE);
        }
        if (hasCause(failure, CannotCreateTransactionException.class)
                || hasCause(failure, CannotGetJdbcConnectionException.class)
                || hasCause(failure, DataAccessResourceFailureException.class)) {
            return Optional.of(UNREACHABLE);
        }
        // A commit or rollback that failed without any SQLSTATE: the connection itself is gone.
        if (state == null && hasCause(failure, TransactionSystemException.class)) {
            return Optional.of(UNREACHABLE);
        }
        return hasCause(failure, TransientDataAccessException.class) ? Optional.of(BUSY) : Optional.empty();
    }

    /** The first SQLSTATE behind a failure, or null. */
    public static String sqlState(Throwable failure) {
        for (Throwable t : lineage(failure)) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    /** A chain of causes is followed this far and no further, so that a cycle in it cannot loop. */
    private static final int LONGEST_LINEAGE_FOLLOWED = 64;

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        return lineage(failure).stream().anyMatch(type::isInstance);
    }

    /**
     * Everything behind a failure, earliest explanation first: its causes and, where a
     * rollback that itself failed has replaced the original failure, that original too.
     */
    private static List<Throwable> lineage(Throwable failure) {
        List<Throwable> seen = new ArrayList<>();
        Deque<Throwable> pending = new ArrayDeque<>();
        if (failure != null) {
            pending.add(failure);
        }
        while (!pending.isEmpty() && seen.size() < LONGEST_LINEAGE_FOLLOWED) {
            Throwable next = pending.poll();
            if (seen.stream().anyMatch(t -> t == next)) {
                continue;
            }
            seen.add(next);
            if (next instanceof TransactionSystemException tx && tx.getApplicationException() != null) {
                pending.add(tx.getApplicationException());
            }
            if (next.getCause() != null) {
                pending.add(next.getCause());
            }
        }
        return seen;
    }
}
