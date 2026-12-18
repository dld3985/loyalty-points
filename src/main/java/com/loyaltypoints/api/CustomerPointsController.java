package com.loyaltypoints.api;

import com.loyaltypoints.api.model.BalanceResponse;
import com.loyaltypoints.api.model.PurchaseRequest;
import com.loyaltypoints.api.model.PurchaseResponse;
import com.loyaltypoints.api.model.RedemptionRequest;
import com.loyaltypoints.api.model.RedemptionResponse;
import com.loyaltypoints.api.model.RefundRequest;
import com.loyaltypoints.api.model.RefundResponse;
import com.loyaltypoints.api.model.TierResponse;
import com.loyaltypoints.domain.Identifiers;
import com.loyaltypoints.service.BalanceService;
import com.loyaltypoints.service.PurchaseService;
import com.loyaltypoints.service.RedemptionService;
import com.loyaltypoints.service.RefundService;
import com.loyaltypoints.service.Results.PurchaseResult;
import com.loyaltypoints.service.Results.RedemptionResult;
import com.loyaltypoints.service.Results.RefundResult;
import com.loyaltypoints.service.TierService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The operations: record a purchase, read the balance and tier, redeem, refund. What goes in
 * and out over HTTP is the API model ({@code api.model}); what the services take and return
 * is theirs. This class translates between the two and decides the status.
 */
@RestController
@RequestMapping(path = ApiRoutes.BASE, produces = MediaType.APPLICATION_JSON_VALUE)
public class CustomerPointsController {

    private final PurchaseService purchases;
    private final BalanceService balances;
    private final RedemptionService redemptions;
    private final RefundService refunds;
    private final TierService tiers;

    public CustomerPointsController(
            PurchaseService purchases,
            BalanceService balances,
            RedemptionService redemptions,
            RefundService refunds,
            TierService tiers) {
        this.purchases = purchases;
        this.balances = balances;
        this.redemptions = redemptions;
        this.refunds = refunds;
        this.tiers = tiers;
    }

    @PostMapping(path = "/customers/{customerId}/purchases", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PurchaseResponse> recordPurchase(
            @PathVariable String customerId, @RequestBody PurchaseRequest request) {
        PurchaseResult result = purchases.record(
                customerId, request.purchaseId(), request.amount(), request.currency(), request.occurredAt());
        return ResponseEntity.status(createdUnless(result.replayed())).body(PurchaseResponse.from(result));
    }

    @GetMapping("/customers/{customerId}/balance")
    public BalanceResponse balance(@PathVariable String customerId) {
        return BalanceResponse.from(balances.balance(customerId));
    }

    @GetMapping("/customers/{customerId}/tier")
    public TierResponse tier(@PathVariable String customerId) {
        return TierResponse.from(tiers.tier(customerId));
    }

    @PostMapping(
            path = "/customers/{customerId}/purchases/{purchaseId}/refunds",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RefundResponse> refund(
            @PathVariable String customerId, @PathVariable String purchaseId, @RequestBody RefundRequest request) {
        RefundResult result =
                refunds.refund(customerId, purchaseId, request.refundId(), request.amount(), request.currency());
        return ResponseEntity.status(createdUnless(result.replayed())).body(RefundResponse.from(result));
    }

    @PostMapping(path = "/customers/{customerId}/redemptions", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<RedemptionResponse> redeem(
            @PathVariable String customerId,
            @RequestHeader(name = Identifiers.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @RequestBody RedemptionRequest request) {
        RedemptionResult result = redemptions.redeem(customerId, idempotencyKey, request.rewardCode());
        return ResponseEntity.status(createdUnless(result.replayed())).body(RedemptionResponse.from(result));
    }

    /** 201 for something newly recorded; 200 when the same request had been made before and nothing changed. */
    private static HttpStatus createdUnless(boolean replayed) {
        return replayed ? HttpStatus.OK : HttpStatus.CREATED;
    }
}
