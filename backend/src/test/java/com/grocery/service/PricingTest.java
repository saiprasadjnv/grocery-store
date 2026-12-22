package com.grocery.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.grocery.domain.Cart;
import com.grocery.domain.Inputs.CartItem;
import com.grocery.domain.Product;
import com.grocery.domain.Quote;
import com.grocery.domain.Serviceability;

class PricingTest {
    private static final Serviceability DELIVERS = new Serviceability("560001", true, 3000, "Same day");
    private static final Serviceability NO_DELIVERY = new Serviceability("110001", false, 0, "");

    private static final Map<String, Product> CATALOG = Map.of(
            "milk", product("milk", "Milk", 2800, 10, true),
            "rice", product("rice", "Rice", 32000, 2, true),
            "mango", product("mango", "Mango", 12000, 0, true),
            "hidden", product("hidden", "Old stock", 5000, 9, false));

    private static Product product(String id, String title, long price, long stock, boolean active) {
        return new Product(id, "SKU-" + id, title, "Test", "1 unit", price, stock, active, "", "", "2026-01-01T00:00:00Z", null);
    }

    private static Quote quote(Serviceability area, CartItem... items) {
        return Pricing.quote(Cart.of(List.of(items)), CATALOG, area);
    }

    @Test
    void addsLinesAndDeliveryFee() {
        Quote quote = quote(DELIVERS, new CartItem("milk", 3), new CartItem("rice", 1));
        assertTrue(quote.ok());
        assertEquals(2, quote.items().size());
        assertEquals(8400, quote.items().get(0).lineTotal());
        assertEquals(40400, quote.subtotal());
        assertEquals(3000, quote.deliveryFee());
        assertEquals(43400, quote.total());
        assertEquals("Same day", quote.eta());
    }

    @Test
    void usesCatalogPricesWhateverTheClientSends() {
        // A cart carries only product IDs and quantities, so there is no client price to trust.
        Quote quote = quote(DELIVERS, new CartItem("milk", 1));
        assertEquals(2800, quote.items().get(0).unitPrice());
    }

    @Test
    void reportsShortStockWithWhatIsLeft() {
        Quote quote = quote(DELIVERS, new CartItem("rice", 5));
        assertFalse(quote.ok());
        assertEquals(1, quote.problems().size());
        assertEquals("rice", quote.problems().get(0).productId());
        assertEquals(2, quote.problems().get(0).available());
    }

    @Test
    void soldOutHiddenAndUnknownItemsAreUnavailable() {
        Quote quote = quote(DELIVERS, new CartItem("mango", 1), new CartItem("hidden", 1), new CartItem("nope", 1), new CartItem("milk", 1));
        assertFalse(quote.ok());
        assertEquals(List.of("mango", "hidden", "nope"), quote.problems().stream().map(p -> p.productId()).toList());
        assertTrue(quote.problems().stream().allMatch(p -> p.available() == 0));
        // Hidden and unknown items are never priced.
        assertEquals(List.of("mango", "milk"), quote.items().stream().map(l -> l.productId()).toList());
    }

    @Test
    void anAreaWeDoNotServeIsNeverOk() {
        Quote quote = quote(NO_DELIVERY, new CartItem("milk", 1));
        assertFalse(quote.serviceable());
        assertFalse(quote.ok());
        assertEquals(0, quote.deliveryFee());
        assertEquals(2800, quote.total());
    }
}
