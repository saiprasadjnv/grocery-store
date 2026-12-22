package com.grocery.domain;

import java.util.List;

/**
 * The shapes of the JSON bodies the API accepts. Every field is optional here on purpose: a missing
 * field arrives as null and is rejected by Validate with a message that names the field.
 */
public final class Inputs {
    private Inputs() {}

    public record CartItem(String productId, Integer qty) {}

    public record QuoteRequest(String pin, List<CartItem> items) {}

    public record CustomerDetails(String name, String phone, String address, String pin) {}

    public record PlaceOrder(String idempotencyKey, String paymentMethod, CustomerDetails customer, List<CartItem> items) {}

    public record OrderLookup(String orderId) {}

    /** phone proves a guest order is yours; a signed-in customer reporting on their own order leaves it out. */
    public record IssueReport(String phone, String reason, String note) {}

    public record IssueResolution(String decision, String note, String refundRef) {}

    public record StatusChange(String status, String courier, String trackingRef, String note) {}

    public record ProductDetails(String sku, String title, String category, String unit, Long price, Long stock,
                                 Boolean active, String emoji, String imageUrl) {}

    /** change is how many units to add (positive) or take away (negative). */
    public record StockChange(Long change, String reason) {}

    public record AreaDetails(Long deliveryFee, String eta, Boolean active) {}

    /** data is the picture file, base64-encoded. */
    public record PictureUpload(String data) {}

    /** The product's pictures in the order to show them. Leaving one out removes it. */
    public record PictureOrder(List<String> pictures) {}
}
