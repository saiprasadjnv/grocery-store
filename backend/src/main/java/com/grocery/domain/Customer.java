package com.grocery.domain;

/** Who an order is delivered to. */
public record Customer(String name, String phone, String address, String pin) {

    /**
     * Enough for someone to recognize their own order, not enough to learn who someone else is:
     * first name, the last four digits of the phone number, and the PIN code. No address.
     */
    public Customer masked() {
        String firstName = name == null ? "" : name.trim().split("\\s+")[0];
        String phoneEnd = phone == null || phone.length() < 4 ? "" : "••••••" + phone.substring(phone.length() - 4);
        return new Customer(firstName, phoneEnd, null, pin);
    }
}
