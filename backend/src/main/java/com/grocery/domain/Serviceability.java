package com.grocery.domain;

/** Whether the shop delivers to a PIN code, and at what fee (paise) and delivery window. */
public record Serviceability(String pin, boolean serviceable, long deliveryFee, String eta) {
}
