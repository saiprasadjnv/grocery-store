package com.grocery.domain;

/** The life of an order. It moves forward one step at a time and can be cancelled until delivered. */
public enum OrderStatus {
    PLACED, ACCEPTED, PACKED, DISPATCHED, DELIVERED, CANCELLED;

    public boolean canMoveTo(OrderStatus next) {
        return switch (this) {
            case PLACED -> next == ACCEPTED || next == CANCELLED;
            case ACCEPTED -> next == PACKED || next == CANCELLED;
            case PACKED -> next == DISPATCHED || next == CANCELLED;
            case DISPATCHED -> next == DELIVERED || next == CANCELLED;
            case DELIVERED, CANCELLED -> false;
        };
    }

    /** Stock goes back on the shelf only if the order is cancelled before it leaves the shop. */
    public boolean stockReturnsOnCancel() {
        return this == PLACED || this == ACCEPTED || this == PACKED;
    }
}
