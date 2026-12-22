package com.grocery.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.grocery.domain.Cart;
import com.grocery.domain.OrderLine;
import com.grocery.domain.Problem;
import com.grocery.domain.Product;
import com.grocery.domain.Quote;
import com.grocery.domain.Serviceability;

/** Works out what a cart costs. Pure arithmetic over data already loaded, so it is easy to test. */
public final class Pricing {
    private Pricing() {}

    /** Prices, stock and the delivery fee always come from our own records, never from the client. */
    public static Quote quote(Cart cart, Map<String, Product> catalog, Serviceability area) {
        List<OrderLine> lines = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        long subtotal = 0;
        for (var entry : cart.lines().entrySet()) {
            String productId = entry.getKey();
            int qty = entry.getValue();
            Product product = catalog.get(productId);
            if (product == null || !product.active()) {
                problems.add(Problem.unavailable(productId, product == null ? "This item" : product.title()));
                continue;
            }
            if (product.stock() < qty) problems.add(Problem.shortOf(productId, product.title(), product.stock()));
            long lineTotal = product.price() * qty;
            lines.add(new OrderLine(productId, product.title(), product.unit(), product.emoji(), product.price(), qty, lineTotal));
            subtotal += lineTotal;
        }
        long deliveryFee = area.serviceable() ? area.deliveryFee() : 0;
        return new Quote(area.pin(), area.serviceable(), area.eta(), lines, problems, subtotal, deliveryFee,
                subtotal + deliveryFee, area.serviceable() && problems.isEmpty());
    }
}
