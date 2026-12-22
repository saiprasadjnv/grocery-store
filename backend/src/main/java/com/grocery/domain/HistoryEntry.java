package com.grocery.domain;

/** One line of an order's timeline: who did what, and when. */
public record HistoryEntry(String at, OrderStatus status, String by, String note) {
}
