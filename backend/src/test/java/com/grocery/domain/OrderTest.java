package com.grocery.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.grocery.http.Json;

class OrderTest {
    private static Order order(String accountId) {
        return new Order("GR-TQFE8X-K7M2-Q9XA", OrderStatus.ACCEPTED, "COD", "PENDING",
                new Customer("Asha Rao", "9876543210", "12 MG Road, Bengaluru", "560001"),
                List.of(new OrderLine("p-milk", "Toned Milk", "500 ml", "🥛", 2800, 2, 5600)),
                5600, 3000, 8600, "Same day", null, null, "t", "t",
                List.of(new HistoryEntry("t", OrderStatus.PLACED, "customer", null),
                        new HistoryEntry("t", OrderStatus.ACCEPTED, "owner@example.com", null)),
                null, accountId, accountId == null ? null : "asha@example.com");
    }

    @Test
    void trackingByOrderIdShowsProgressButNotWhoOrWhere() throws Exception {
        Order seen = order(null).forTracking();
        assertEquals(OrderStatus.ACCEPTED, seen.status());
        assertEquals(8600, seen.total());
        assertEquals(1, seen.items().size());
        assertEquals(new Customer("Asha", "••••••3210", null, "560001"), seen.customer());

        String json = Json.MAPPER.writeValueAsString(seen);
        for (String secret : new String[] {"Rao", "987654", "MG Road", "owner@example.com"})
            assertFalse(json.contains(secret), secret);
    }

    @Test
    void theOwnerSeesTheirDeliveryDetailsButNeverAccountOrStaffDetails() throws Exception {
        Order seen = order("account-1").forCustomer();
        assertEquals("12 MG Road, Bengaluru", seen.customer().address());
        assertNull(seen.accountId());
        assertNull(seen.accountEmail());
        String json = Json.MAPPER.writeValueAsString(seen);
        assertFalse(json.contains("account-1"));
        assertFalse(json.contains("owner@example.com"));
        assertFalse(Json.MAPPER.writeValueAsString(order("account-1").forTracking()).contains("asha@example.com"));
    }

    @Test
    void anOrderBelongsOnlyToTheAccountThatPlacedIt() {
        assertTrue(order("account-1").belongsTo(new Account("account-1", "asha@example.com")));
        assertFalse(order("account-1").belongsTo(new Account("account-2", "asha@example.com")));
        assertFalse(order("account-1").belongsTo(null));
        assertFalse(order(null).belongsTo(new Account("account-1", "asha@example.com")));
    }

    @Test
    void maskingCopesWithShortOrMissingDetails() {
        assertEquals(new Customer("", "", null, null), new Customer(null, null, null, null).masked());
        assertEquals(new Customer("A", "", null, "560001"), new Customer("  A  ", "12", "x", "560001").masked());
    }

    @Test
    void orderIdsAreLongRandomAndSortByTime() {
        String id = Ids.newOrderId(1_800_000_000L);
        assertTrue(id.matches("GR-[0-9A-Z]{6}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}"), id);
        assertEquals(id, Ids.orderId(id));
        assertTrue(Ids.newOrderId(1_800_000_000L).compareTo(Ids.newOrderId(1_800_000_001L)) < 0);

        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 2000; i++) ids.add(Ids.newOrderId(1_800_000_000L));
        assertEquals(2000, ids.size());
    }

    @Test
    void typedOrderIdsAreTidiedAndNonsenseIsRefused() {
        assertEquals("GR-TQFE8X-K7M2-Q9XA", Ids.orderId("  gr-tqfe8x-k7m2-q9xa "));
        for (String bad : new String[] {null, "", "GR-TQFE8X", "GR-TQFE8X-K7M2", "GR-TQFE8X-K7M2-Q9X", "XX-TQFE8X-K7M2-Q9XA",
                "GR-TQFE8X-K7M2-Q9XA-EXTRA", "GR-TQFE8X-O0I1-Q9XA", "ORDER", "../PRODUCT"})
            assertNull(Ids.orderId(bad), String.valueOf(bad));
    }
}
