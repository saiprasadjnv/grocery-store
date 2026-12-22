package com.grocery.domain;

import java.util.List;

/** An order as stored. Amounts are in paise. */
public record Order(String id, OrderStatus status, String paymentMethod, String paymentStatus, Customer customer,
                    List<OrderLine> items, long subtotal, long deliveryFee, long total, String eta, String courier,
                    String trackingRef, String createdAt, String updatedAt, List<HistoryEntry> history, Issue issue) {

    public static final String CASH_ON_DELIVERY = "COD";
    public static final String PAYMENT_PENDING = "PENDING", PAYMENT_PAID = "PAID", PAYMENT_VOID = "VOID";

    /** The order as its customer may see it: staff email addresses are replaced with "store". */
    public Order forCustomer() {
        List<HistoryEntry> publicHistory = history == null ? List.of() : history.stream()
                .map(h -> new HistoryEntry(h.at(), h.status(), "customer".equals(h.by()) ? "you" : "store", h.note()))
                .toList();
        return new Order(id, status, paymentMethod, paymentStatus, customer, items, subtotal, deliveryFee, total, eta,
                courier, trackingRef, createdAt, updatedAt, publicHistory, issue == null ? null : issue.withoutStaffNames());
    }
}
