package com.grocery.domain;

/** A PIN code the shop delivers to. The id is the PIN code; the fee is in paise. */
public record DeliveryArea(String id, long deliveryFee, String eta, boolean active, String updatedAt) {
}
