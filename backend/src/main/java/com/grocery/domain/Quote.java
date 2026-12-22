package com.grocery.domain;

import java.util.List;

/** The server's answer to "what would this cart cost, delivered to this PIN code?". Amounts in paise. */
public record Quote(String pin, boolean serviceable, String eta, List<OrderLine> items, List<Problem> problems,
                    long subtotal, long deliveryFee, long total, boolean ok) {
}
