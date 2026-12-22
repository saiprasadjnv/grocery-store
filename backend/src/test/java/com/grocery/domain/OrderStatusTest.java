package com.grocery.domain;

import static com.grocery.domain.OrderStatus.ACCEPTED;
import static com.grocery.domain.OrderStatus.CANCELLED;
import static com.grocery.domain.OrderStatus.DELIVERED;
import static com.grocery.domain.OrderStatus.DISPATCHED;
import static com.grocery.domain.OrderStatus.PACKED;
import static com.grocery.domain.OrderStatus.PLACED;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OrderStatusTest {

    @Test
    void movesForwardOneStepAtATime() {
        assertTrue(PLACED.canMoveTo(ACCEPTED));
        assertTrue(ACCEPTED.canMoveTo(PACKED));
        assertTrue(PACKED.canMoveTo(DISPATCHED));
        assertTrue(DISPATCHED.canMoveTo(DELIVERED));
        assertFalse(PLACED.canMoveTo(PACKED));
        assertFalse(PLACED.canMoveTo(DELIVERED));
        assertFalse(PACKED.canMoveTo(ACCEPTED));
        assertFalse(PLACED.canMoveTo(PLACED));
    }

    @Test
    void canBeCancelledUntilDelivered() {
        for (OrderStatus status : new OrderStatus[] {PLACED, ACCEPTED, PACKED, DISPATCHED}) assertTrue(status.canMoveTo(CANCELLED));
        assertFalse(DELIVERED.canMoveTo(CANCELLED));
    }

    @Test
    void finishedOrdersNeverChange() {
        for (OrderStatus next : OrderStatus.values()) {
            assertFalse(DELIVERED.canMoveTo(next));
            assertFalse(CANCELLED.canMoveTo(next));
        }
    }

    @Test
    void stockReturnsOnlyIfCancelledBeforeDispatch() {
        assertTrue(PLACED.stockReturnsOnCancel());
        assertTrue(ACCEPTED.stockReturnsOnCancel());
        assertTrue(PACKED.stockReturnsOnCancel());
        assertFalse(DISPATCHED.stockReturnsOnCancel());
    }
}
