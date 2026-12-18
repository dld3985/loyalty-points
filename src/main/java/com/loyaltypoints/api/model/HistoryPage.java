package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.Page;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

/**
 * One page of a customer's history, newest first. {@code nextBefore} is absent on the last
 * page. Schemas {@code PurchaseHistory}, {@code PointsHistory} and the others ending in History.
 */
public record HistoryPage<T>(String customerId, Instant asOf, List<T> items, Long nextBefore) {

    public static <S, T> HistoryPage<T> from(Page<S> page, Function<S, T> item) {
        return new HistoryPage<>(
                page.customerId(), page.asOf(), page.items().stream().map(item).toList(), page.nextBefore());
    }
}
