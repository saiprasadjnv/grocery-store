package com.grocery.domain;

/** Why a customer can ask for a refund or replacement. Change of mind is deliberately not here. */
public enum IssueReason {
    WRONG_ITEM, DAMAGED, EXPIRED, MISSING_ITEM, NOT_DELIVERED, PAYMENT
}
