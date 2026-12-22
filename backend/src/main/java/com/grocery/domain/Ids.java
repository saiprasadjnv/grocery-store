package com.grocery.domain;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.regex.Pattern;

/** IDs and timestamps. */
public final class Ids {
    private Ids() {}

    private static final SecureRandom RANDOM = new SecureRandom();
    /** No 0/O or 1/I, so an ID read over the phone can't be misheard. */
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    private static final Pattern ORDER_ID = Pattern.compile("GR-[0-9A-Z]{6,7}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}");

    /**
     * Order IDs start with the time, so they sort by creation order, and end with eight random
     * characters. A guest tracks an order with nothing but its ID, so the random part has to be
     * long enough that nobody can find an order by guessing (32^8, about a trillion, per second).
     */
    public static String newOrderId(long epochSeconds) {
        return "GR-" + Long.toString(epochSeconds, 36).toUpperCase(Locale.ROOT) + "-" + random(4) + "-" + random(4);
    }

    /** An order ID as typed by a person (spaces, lower case) in its stored form, or null if it can't be one. */
    public static String orderId(String typed) {
        String id = typed == null ? "" : typed.trim().toUpperCase(Locale.ROOT);
        return ORDER_ID.matcher(id).matches() ? id : null;
    }

    public static String random(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        return sb.toString();
    }

    public static String timestamp(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MILLIS).toString();
    }

    public static String now() {
        return timestamp(Instant.now());
    }
}
