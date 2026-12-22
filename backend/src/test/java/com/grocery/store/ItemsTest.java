package com.grocery.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.grocery.domain.Customer;
import com.grocery.domain.HistoryEntry;
import com.grocery.domain.Issue;
import com.grocery.domain.IssueReason;
import com.grocery.domain.Order;
import com.grocery.domain.OrderLine;
import com.grocery.domain.OrderStatus;
import com.grocery.domain.Product;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

class ItemsTest {

    private static <T> T roundTrip(T record, String id, Class<T> type) {
        Map<String, AttributeValue> item = new HashMap<>(Items.write(record));
        item.put("pk", AttributeValue.fromS("KIND"));
        item.put("sk", AttributeValue.fromS(id));
        return Items.read(item, type);
    }

    @Test
    void productSurvivesARoundTrip() {
        Product product = new Product("p-milk", "DAI-001", "Toned Milk", "Dairy", "500 ml", 2800, 50, true, "🥛", "", "2026-01-01T00:00:00Z",
                List.of("p-milk-front.jpg", "p-milk-back.png"));
        Map<String, AttributeValue> item = Items.write(product);
        assertFalse(item.containsKey("id"), "the id is the sort key, not an attribute");
        assertEquals("2800", item.get("price").n());
        assertEquals(Boolean.TRUE, item.get("active").bool());
        assertEquals(product, roundTrip(product, "p-milk", Product.class));
    }

    @Test
    void picturesKeepTheirOrderAndAProductWithoutAnyStoresNothing() {
        Product product = new Product("p-milk", "DAI-001", "Toned Milk", "Dairy", "500 ml", 2800, 50, true, "🥛", "", "2026-01-01T00:00:00Z",
                List.of("c.jpg", "a.jpg", "b.jpg"));
        Map<String, AttributeValue> item = Items.write(product);
        assertEquals(List.of("c.jpg", "a.jpg", "b.jpg"), item.get("pictures").l().stream().map(AttributeValue::s).toList());
        assertEquals(List.of("c.jpg", "a.jpg", "b.jpg"), roundTrip(product, "p-milk", Product.class).pictureList());

        Product plain = new Product("p-rice", "STA-001", "Rice", "Staples", "5 kg", 32050, 2, true, "", "", "2026-01-01T00:00:00Z", null);
        assertFalse(Items.write(plain).containsKey("pictures"));
        assertEquals(List.of(), roundTrip(plain, "p-rice", Product.class).pictureList());
    }

    @Test
    void orderWithNestedRecordsSurvivesARoundTrip() {
        Order order = new Order("GR-ABC123-XY42", OrderStatus.DISPATCHED, "COD", "PENDING",
                new Customer("Asha", "9876543210", "12 MG Road, Bengaluru", "560001"),
                List.of(new OrderLine("p-milk", "Toned Milk", "500 ml", "🥛", 2800, 2, 5600)),
                5600, 3000, 8600, "Same day", "Porter", "PT-1", "2026-01-01T10:00:00Z", "2026-01-01T12:00:00Z",
                List.of(new HistoryEntry("2026-01-01T10:00:00Z", OrderStatus.PLACED, "customer", null),
                        new HistoryEntry("2026-01-01T12:00:00Z", OrderStatus.DISPATCHED, "owner@example.com", "left at 12")),
                Issue.open(IssueReason.DAMAGED, "leaking", "2026-01-02T09:00:00Z"), "account-1", "asha@example.com");
        assertEquals(order, roundTrip(order, order.id(), Order.class));
    }

    @Test
    void emptyFieldsAreLeftOut() {
        Order order = new Order("GR-1", OrderStatus.PLACED, "COD", "PENDING", new Customer("A", "9876543210", "x", "560001"),
                List.of(), 0, 0, 0, "", null, null, "t", "t", List.of(), null, null, null);
        Map<String, AttributeValue> item = Items.write(order);
        // A guest order must have no accountId at all: that is what keeps it out of the "my orders" index.
        assertFalse(item.containsKey("accountId"));
        assertFalse(item.containsKey("courier"));
        assertFalse(item.containsKey("issue"));
        assertTrue(item.containsKey("history"));
    }

    @Test
    void customersNeverSeeStaffEmailAddresses() {
        Order order = new Order("GR-1", OrderStatus.ACCEPTED, "COD", "PENDING", new Customer("A", "9876543210", "x", "560001"),
                List.of(), 0, 0, 0, "", null, null, "t", "t",
                List.of(new HistoryEntry("t", OrderStatus.PLACED, "customer", null),
                        new HistoryEntry("t", OrderStatus.ACCEPTED, "owner@example.com", null)),
                Issue.open(IssueReason.EXPIRED, "", "t").resolved(com.grocery.domain.IssueDecision.REFUND, "sorry", "R-1", "t", "owner@example.com"),
                null, null);
        Order seen = order.forCustomer();
        assertEquals(List.of("you", "store"), seen.history().stream().map(HistoryEntry::by).toList());
        assertEquals(null, seen.issue().resolvedBy());
        assertEquals("R-1", seen.issue().refundRef());
    }

    @Test
    void expressionValuesAcceptRecordsAndEnums() {
        Map<String, AttributeValue> values = Items.values(Map.of(
                ":to", OrderStatus.PACKED,
                ":entry", List.of(new HistoryEntry("t", OrderStatus.PACKED, "a@b.c", null)),
                ":q", 3, ":yes", true));
        assertEquals("PACKED", values.get(":to").s());
        assertEquals("3", values.get(":q").n());
        assertEquals(Boolean.TRUE, values.get(":yes").bool());
        Map<String, AttributeValue> entry = values.get(":entry").l().get(0).m();
        assertEquals("PACKED", entry.get("status").s());
        assertFalse(entry.containsKey("note"));
    }
}
