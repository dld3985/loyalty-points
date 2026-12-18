package com.loyaltypoints.api;

import com.loyaltypoints.api.model.ActivityItem;
import com.loyaltypoints.api.model.CustomerListResponse;
import com.loyaltypoints.api.model.DebtItem;
import com.loyaltypoints.api.model.GrantItem;
import com.loyaltypoints.api.model.HistoryPage;
import com.loyaltypoints.api.model.LedgerItem;
import com.loyaltypoints.api.model.PurchaseItem;
import com.loyaltypoints.api.model.RedemptionItem;
import com.loyaltypoints.api.model.RefundItem;
import com.loyaltypoints.service.HistoryService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only views of what is recorded. Paging values arrive as text and are validated by the
 * service, so a bad one is refused with the same problem document as any other invalid field.
 * What the service returns is translated into the API model before it leaves.
 */
@RestController
@RequestMapping(path = ApiRoutes.BASE, produces = MediaType.APPLICATION_JSON_VALUE)
public class HistoryController {

    private final HistoryService history;

    public HistoryController(HistoryService history) {
        this.history = history;
    }

    @GetMapping("/customers")
    public CustomerListResponse customers(
            @RequestParam(required = false) String limit, @RequestParam(required = false) String after) {
        return CustomerListResponse.from(history.customers(limit, after));
    }

    @GetMapping("/customers/{customerId}/purchases")
    public HistoryPage<PurchaseItem> purchases(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.purchases(customerId, limit, before), PurchaseItem::from);
    }

    @GetMapping("/customers/{customerId}/grants")
    public HistoryPage<GrantItem> grants(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.grants(customerId, limit, before), GrantItem::from);
    }

    @GetMapping("/customers/{customerId}/redemptions")
    public HistoryPage<RedemptionItem> redemptions(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.redemptions(customerId, limit, before), RedemptionItem::from);
    }

    @GetMapping("/customers/{customerId}/refunds")
    public HistoryPage<RefundItem> refunds(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.refunds(customerId, limit, before), RefundItem::from);
    }

    @GetMapping("/customers/{customerId}/debt")
    public HistoryPage<DebtItem> debt(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.debt(customerId, limit, before), DebtItem::from);
    }

    @GetMapping("/customers/{customerId}/ledger")
    public HistoryPage<LedgerItem> ledger(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.ledger(customerId, limit, before), LedgerItem::from);
    }

    @GetMapping("/customers/{customerId}/activity")
    public HistoryPage<ActivityItem> activity(
            @PathVariable String customerId,
            @RequestParam(required = false) String limit,
            @RequestParam(required = false) String before) {
        return HistoryPage.from(history.activity(customerId, limit, before), ActivityItem::from);
    }
}
