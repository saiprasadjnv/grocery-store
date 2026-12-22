package com.grocery.domain;

import java.util.List;

/**
 * A catalog item and its stock. Price is in paise (₹1 = 100).
 *
 * pictures holds the file names of the uploaded pictures, in the order the admin chose: the
 * first is the one shoppers see first. It is null for a product that never had any.
 */
public record Product(String id, String sku, String title, String category, String unit, long price, long stock,
                      boolean active, String emoji, String imageUrl, String updatedAt, List<String> pictures) {

    /** The uploaded pictures in display order; empty if there are none. */
    public List<String> pictureList() {
        return pictures == null ? List.of() : pictures;
    }
}
