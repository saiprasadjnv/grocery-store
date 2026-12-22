package com.grocery.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.grocery.error.ApiException;

/** A validated cart: product ID to quantity, in the order the customer added them. */
public record Cart(Map<String, Integer> lines) {
    public static final int MAX_LINES = 30;
    public static final int MAX_QTY_PER_LINE = 20;

    /** Checks the cart a client sent and merges repeated products into one line. */
    public static Cart of(List<Inputs.CartItem> items) {
        if (items == null || items.isEmpty()) throw new ApiException(400, "Your cart is empty.");
        Map<String, Integer> lines = new LinkedHashMap<>();
        for (Inputs.CartItem item : items) {
            if (item == null) throw new ApiException(400, "Invalid cart item.");
            String productId = Validate.text(item.productId(), "productId", 1, 40);
            int qty = (int) Validate.whole(item.qty(), "qty", 1, MAX_QTY_PER_LINE);
            if (lines.merge(productId, qty, Integer::sum) > MAX_QTY_PER_LINE)
                throw new ApiException(400, "You can order at most " + MAX_QTY_PER_LINE + " of one item.");
        }
        if (lines.size() > MAX_LINES) throw new ApiException(400, "Too many different items in one order.");
        return new Cart(lines);
    }
}
