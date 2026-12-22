package com.grocery.domain;

/** A catalog item and its stock. Price is in paise (₹1 = 100). */
public record Product(String id, String sku, String title, String category, String unit, long price, long stock,
                      boolean active, String emoji, String imageUrl, String updatedAt) {
}
