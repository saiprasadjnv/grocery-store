package com.grocery.domain;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** IDs and timestamps. */
public final class Ids {
    private Ids() {}

    private static final SecureRandom RANDOM = new SecureRandom();
    /** No 0/O or 1/I, so an ID read over the phone can't be misheard. */
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    /** Order IDs start with the time, so they sort by creation order, and end with random characters. */
    public static String newOrderId(long epochSeconds) {
        return "GR-" + Long.toString(epochSeconds, 36).toUpperCase() + "-" + random(4);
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
