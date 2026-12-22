package com.grocery.domain;

import java.util.List;

/**
 * An order as stored. Amounts are in paise. accountId and accountEmail are set when a signed-in
 * customer placed the order, and absent for a guest order.
 */
public record Order(String id, OrderStatus status, String paymentMethod, String paymentStatus, Customer customer,
                    List<OrderLine> items, long subtotal, long deliveryFee, long total, String eta, String courier,
                    String trackingRef, String createdAt, String updatedAt, List<HistoryEntry> history, Issue issue,
                    String accountId, String accountEmail) {

    public static final String CASH_ON_DELIVERY = "COD";
    public static final String PAYMENT_PENDING = "PENDING", PAYMENT_PAID = "PAID", PAYMENT_VOID = "VOID";

    public boolean belongsTo(Account account) {
        return account != null && accountId != null && accountId.equals(account.id());
    }

    /** The order as the person who placed it may see it: staff email addresses are replaced with "store". */
    public Order forCustomer() {
        return publicCopy(customer);
    }

    /**
     * The order as anyone holding only its ID may see it. The ID is all a guest has, so it works
     * like a tracking number: it shows progress and what was ordered, but not the address or the
     * full name and phone number.
     */
    public Order forTracking() {
        return publicCopy(customer == null ? null : customer.masked());
    }

    private Order publicCopy(Customer shownCustomer) {
        List<HistoryEntry> publicHistory = history == null ? List.of() : history.stream()
                .map(h -> new HistoryEntry(h.at(), h.status(), "customer".equals(h.by()) ? "you" : "store", h.note()))
                .toList();
        return new Order(id, status, paymentMethod, paymentStatus, shownCustomer, items, subtotal, deliveryFee, total,
                eta, courier, trackingRef, createdAt, updatedAt, publicHistory,
                issue == null ? null : issue.withoutStaffNames(), null, null);
    }
}
