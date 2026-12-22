package com.grocery.domain;

/** Why a cart line can't be fulfilled as asked. */
public record Problem(String productId, long available, String message) {

    public static Problem unavailable(String productId, String title) {
        return new Problem(productId, 0, title + " is no longer available.");
    }

    public static Problem shortOf(String productId, String title, long available) {
        return available <= 0 ? unavailable(productId, title)
                : new Problem(productId, available, "Only " + available + " left of " + title + ".");
    }
}
