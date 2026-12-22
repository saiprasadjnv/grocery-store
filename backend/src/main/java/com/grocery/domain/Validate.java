package com.grocery.domain;

import java.util.Arrays;
import java.util.regex.Pattern;

import com.grocery.error.ApiException;

/** Input checks. Each returns the cleaned value or throws a 400 with a message a person can act on. */
public final class Validate {
    private Validate() {}

    private static final Pattern PHONE = Pattern.compile("[6-9]\\d{9}");
    private static final Pattern PIN = Pattern.compile("[1-9]\\d{5}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9-]{8,64}");

    public static String text(String value, String field, int min, int max) {
        String s = value == null ? "" : value.trim();
        if (s.length() < min || s.length() > max) {
            throw new ApiException(400, min == 0
                    ? "'" + field + "' can be at most " + max + " characters."
                    : "'" + field + "' is required (" + min + "-" + max + " characters).");
        }
        return s;
    }

    public static String optionalText(String value, String field, int max) {
        return text(value, field, 0, max);
    }

    public static long whole(Number value, String field, long min, long max) {
        if (!(value instanceof Integer || value instanceof Long))
            throw new ApiException(400, "'" + field + "' must be a whole number.");
        long n = value.longValue();
        if (n < min || n > max)
            throw new ApiException(400, "'" + field + "' must be between " + min + " and " + max + ".");
        return n;
    }

    public static String phone(String value) {
        String s = value == null ? "" : value.trim();
        if (!PHONE.matcher(s).matches()) throw new ApiException(400, "Enter a valid 10-digit mobile number.");
        return s;
    }

    public static String pin(String value) {
        String s = value == null ? "" : value.trim();
        if (!PIN.matcher(s).matches()) throw new ApiException(400, "Enter a valid 6-digit PIN code.");
        return s;
    }

    public static String idempotencyKey(String value) {
        if (value == null || !IDEMPOTENCY_KEY.matcher(value).matches())
            throw new ApiException(400, "Missing or invalid idempotencyKey.");
        return value;
    }

    public static <E extends Enum<E>> E oneOf(Class<E> type, String value, String field) {
        if (value != null) {
            for (E constant : type.getEnumConstants()) if (constant.name().equals(value)) return constant;
        }
        throw new ApiException(400, "'" + field + "' must be one of " + Arrays.toString(type.getEnumConstants()) + ".");
    }
}
