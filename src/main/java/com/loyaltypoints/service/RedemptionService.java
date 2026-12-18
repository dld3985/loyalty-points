package com.loyaltypoints.service;

import com.loyaltypoints.config.TimeSource;
import com.loyaltypoints.domain.ErrorCode;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.domain.LoyaltyException;
import com.loyaltypoints.domain.PointsLedgerRules;
import com.loyaltypoints.domain.PointsLedgerRules.Allocation;
import com.loyaltypoints.domain.PointsLedgerRules.UsableGrant;
import com.loyaltypoints.logging.LogFields;
import com.loyaltypoints.repository.CatalogRepository;
import com.loyaltypoints.repository.CatalogRepository.RewardRow;
import com.loyaltypoints.repository.RedemptionRepository;
import com.loyaltypoints.repository.RedemptionRepository.RedemptionRow;
import com.loyaltypoints.service.Results.AllocationView;
import com.loyaltypoints.service.Results.RedemptionResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RedemptionService {

    private static final Logger log = LoggerFactory.getLogger(RedemptionService.class);

    private final CatalogRepository catalog;
    private final RedemptionRepository redemptions;
    private final PointsAccount account;
    private final TimeSource time;

    public RedemptionService(
            CatalogRepository catalog, RedemptionRepository redemptions, PointsAccount account, TimeSource time) {
        this.catalog = catalog;
        this.redemptions = redemptions;
        this.account = account;
        this.time = time;
    }

    /**
     * Redeems a reward in one transaction. The customer's row lock is taken first, so two
     * redemptions for the same customer run one after the other and cannot spend the same points.
     */
    @Transactional
    public RedemptionResult redeem(String customerIdInput, String idempotencyKeyInput, String rewardCodeInput) {
        String customerId = Identifiers.customerId(customerIdInput);
        String idempotencyKey = Identifiers.idempotencyKey(idempotencyKeyInput);
        String rewardCode = Identifiers.rewardCode(rewardCodeInput);

        if (!account.lock(customerId)) {
            throw LoyaltyException.customerNotFound(customerId);
        }
        Instant now = time.now();

        Optional<RedemptionRow> previous = redemptions.findByIdempotencyKey(customerId, idempotencyKey);
        if (previous.isPresent()) {
            return replay(previous.get(), rewardCode, now);
        }

        RewardRow reward = catalog.findReward(rewardCode)
                .orElseThrow(
                        () -> new LoyaltyException(ErrorCode.REWARD_NOT_FOUND, "No reward with code " + rewardCode));
        if (!reward.active()) {
            throw new LoyaltyException(ErrorCode.REWARD_UNAVAILABLE, "Reward " + rewardCode + " is not available");
        }

        // Nothing can be spent while points are owed from a refund.
        account.settleDebt(customerId, now);
        List<UsableGrant> usable = account.usable(customerId, now);
        List<Allocation> allocations = PointsLedgerRules.allocate(usable, reward.costPoints());

        long redemptionId = redemptions.insert(customerId, rewardCode, reward.costPoints(), idempotencyKey, now);
        for (Allocation allocation : allocations) {
            account.take(allocation.grantId(), allocation.points());
            redemptions.insertAllocation(redemptionId, allocation.grantId(), allocation.points());
        }
        account.journalRedemption(customerId, reward.costPoints(), redemptionId, now);

        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.REWARD_REDEEMED)
                .addKeyValue(LogFields.REDEMPTION_ID, redemptionId)
                .addKeyValue(LogFields.REWARD, rewardCode)
                .addKeyValue(LogFields.POINTS, reward.costPoints())
                .log("Reward redeemed");
        return new RedemptionResult(
                redemptionId,
                customerId,
                rewardCode,
                reward.costPoints(),
                now,
                allocations.stream()
                        .map(a -> new AllocationView(a.grantId(), a.points(), a.expiresAt()))
                        .toList(),
                PointsLedgerRules.total(usable) - reward.costPoints(),
                false);
    }

    private RedemptionResult replay(RedemptionRow previous, String rewardCode, Instant now) {
        if (!previous.rewardCode().equals(rewardCode)) {
            throw new LoyaltyException(
                    ErrorCode.IDEMPOTENCY_KEY_CONFLICT,
                    "This Idempotency-Key was already used for a different redemption");
        }
        log.atInfo()
                .addKeyValue(LogFields.EVENT, LogFields.Events.REDEMPTION_REPLAYED)
                .addKeyValue(LogFields.REDEMPTION_ID, previous.id())
                .addKeyValue(LogFields.REWARD, previous.rewardCode())
                .log("Redemption replayed");
        List<AllocationView> allocations = redemptions.findAllocations(previous.id()).stream()
                .map(a -> new AllocationView(a.grantId(), a.points(), a.grantExpiresAt()))
                .toList();
        return new RedemptionResult(
                previous.id(),
                previous.customerId(),
                previous.rewardCode(),
                previous.pointsSpent(),
                previous.createdAt(),
                allocations,
                account.available(previous.customerId(), now),
                true);
    }
}
