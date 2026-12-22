package com.grocery.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.grocery.domain.Inputs.CartItem;
import com.grocery.error.ApiException;

class CartTest {

    @Test
    void mergesRepeatedProducts() {
        Cart cart = Cart.of(List.of(new CartItem("p-1", 2), new CartItem("p-2", 1), new CartItem("p-1", 3)));
        assertEquals(Map.of("p-1", 5, "p-2", 1), cart.lines());
    }

    @Test
    void rejectsEmptyAndMalformedCarts() {
        assertThrows(ApiException.class, () -> Cart.of(null));
        assertThrows(ApiException.class, () -> Cart.of(List.of()));
        assertThrows(ApiException.class, () -> Cart.of(List.of(new CartItem(null, 1))));
        assertThrows(ApiException.class, () -> Cart.of(List.of(new CartItem("p-1", null))));
        assertThrows(ApiException.class, () -> Cart.of(List.of(new CartItem("p-1", 0))));
        assertThrows(ApiException.class, () -> Cart.of(List.of(new CartItem("p-1", -3))));
    }

    @Test
    void limitsQuantityPerItemEvenAcrossRepeats() {
        assertEquals(20, Cart.of(List.of(new CartItem("p-1", 20))).lines().get("p-1"));
        assertThrows(ApiException.class, () -> Cart.of(List.of(new CartItem("p-1", 21))));
        assertThrows(ApiException.class, () -> Cart.of(List.of(new CartItem("p-1", 15), new CartItem("p-1", 15))));
    }

    @Test
    void limitsNumberOfDifferentItems() {
        List<CartItem> items = new ArrayList<>();
        for (int i = 0; i <= Cart.MAX_LINES; i++) items.add(new CartItem("p-" + i, 1));
        assertThrows(ApiException.class, () -> Cart.of(items));
    }
}
