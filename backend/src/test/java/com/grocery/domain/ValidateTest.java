package com.grocery.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.grocery.error.ApiException;

class ValidateTest {

    @Test
    void acceptsIndianMobileNumbers() {
        assertEquals("9876543210", Validate.phone(" 9876543210 "));
        for (String bad : new String[] {"1234567890", "98765", "98765432101", "98765abcde", "", null})
            assertThrows(ApiException.class, () -> Validate.phone(bad), String.valueOf(bad));
    }

    @Test
    void acceptsSixDigitPinCodes() {
        assertEquals("560001", Validate.pin(" 560001 "));
        for (String bad : new String[] {"056000", "5600", "5600011", "56000a", null})
            assertThrows(ApiException.class, () -> Validate.pin(bad), String.valueOf(bad));
    }

    @Test
    void textIsTrimmedAndLengthChecked() {
        assertEquals("Asha", Validate.text("  Asha ", "name", 2, 60));
        assertThrows(ApiException.class, () -> Validate.text(" A ", "name", 2, 60));
        assertThrows(ApiException.class, () -> Validate.text(null, "name", 2, 60));
        assertThrows(ApiException.class, () -> Validate.text("x".repeat(61), "name", 2, 60));
        assertEquals("", Validate.optionalText(null, "note", 10));
        ApiException e = assertThrows(ApiException.class, () -> Validate.text("", "address", 10, 300));
        assertEquals(400, e.status);
        assertTrue(e.getMessage().contains("address"));
    }

    @Test
    void wholeNumbersOnly() {
        assertEquals(5, Validate.whole(5, "qty", 1, 20));
        assertEquals(5, Validate.whole(5L, "qty", 1, 20));
        assertThrows(ApiException.class, () -> Validate.whole(1.5, "qty", 1, 20));
        assertThrows(ApiException.class, () -> Validate.whole(null, "qty", 1, 20));
        assertThrows(ApiException.class, () -> Validate.whole(0, "qty", 1, 20));
        assertThrows(ApiException.class, () -> Validate.whole(21, "qty", 1, 20));
    }

    @Test
    void enumsMustMatchExactly() {
        assertEquals(IssueReason.DAMAGED, Validate.oneOf(IssueReason.class, "DAMAGED", "reason"));
        assertThrows(ApiException.class, () -> Validate.oneOf(IssueReason.class, "damaged", "reason"));
        assertThrows(ApiException.class, () -> Validate.oneOf(IssueReason.class, "CHANGED_MY_MIND", "reason"));
        assertThrows(ApiException.class, () -> Validate.oneOf(IssueReason.class, null, "reason"));
    }

    @Test
    void orderIdsSortByTimeAndAreEasyToRead() {
        String earlier = Ids.newOrderId(1_800_000_000L);
        String later = Ids.newOrderId(1_800_000_001L);
        assertTrue(earlier.compareTo(later) < 0);
        assertTrue(earlier.matches("GR-[0-9A-Z]{6}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}"), earlier);
    }
}
