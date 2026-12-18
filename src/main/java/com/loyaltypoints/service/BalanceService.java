package com.loyaltypoints.service;

import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.PointsLedgerRules;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import com.loyaltypoints.service.Results.BalanceResult;
import com.loyaltypoints.service.Results.NextExpiry;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BalanceService {

    private final PointsAccount account;
    private final TimeSource time;

    public BalanceService(PointsAccount account, TimeSource time) {
        this.account = account;
        this.time = time;
    }

    /**
     * Available points right now. Expiry is applied here, at read time, so the answer is
     * correct whether or not any background job has run.
     *
     * <p>The points available and the points owed are two queries, so they are read from one
     * snapshot. At the default isolation a refund committing between them would be seen by
     * the second only, and the answer would be a balance the customer never had.
     *
     * <p>TODO(FW-01): read both in one query. A single statement is one snapshot by itself,
     * and would save the two round trips that setting and restoring the isolation costs.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BalanceResult balance(String customerIdInput) {
        String customerId = Identifiers.customerId(customerIdInput);
        if (!account.exists(customerId)) {
            throw LoyaltyException.customerNotFound(customerId);
        }
        Instant now = time.now();
        List<UsableGrant> usable = account.usable(customerId, now);
        NextExpiry next = null;
        if (!usable.isEmpty()) {
            Instant soonest = usable.get(0).expiresAt();
            long points = usable.stream()
                    .filter(g -> g.expiresAt().equals(soonest))
                    .mapToLong(UsableGrant::remainingPoints)
                    .sum();
            next = new NextExpiry(points, soonest);
        }
        long available = PointsLedgerRules.total(usable);
        long debt = account.owed(customerId);
        return new BalanceResult(customerId, available, debt, available - debt, now, next);
    }
}
