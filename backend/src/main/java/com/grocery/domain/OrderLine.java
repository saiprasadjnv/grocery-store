package com.grocery.domain;

/** One product in a quote or an order, with the price fixed at the time of ordering (paise). */
public record OrderLine(String productId, String title, String unit, String emoji, long unitPrice, int qty, long lineTotal) {
}
