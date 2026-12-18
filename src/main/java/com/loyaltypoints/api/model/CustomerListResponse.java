package com.loyaltypoints.api.model;

import com.loyaltypoints.service.History.CustomerPage;
import java.time.Instant;
import java.util.List;

/** One page of customers, in id order. {@code nextAfter} is absent on the last page. Schema {@code CustomerList}. */
public record CustomerListResponse(Instant asOf, List<Customer> items, String nextAfter) {

    public record Customer(String customerId, Instant createdAt) {}

    public static CustomerListResponse from(CustomerPage page) {
        return new CustomerListResponse(
                page.asOf(),
                page.items().stream()
                        .map(customer -> new Customer(customer.customerId(), customer.createdAt()))
                        .toList(),
                page.nextAfter());
    }
}
