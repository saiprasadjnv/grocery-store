package com.grocery.domain;

/** A customer's complaint about an order and how the shop resolved it. */
public record Issue(String status, IssueReason reason, String note, String createdAt, IssueDecision decision,
                    String resolutionNote, String refundRef, String resolvedAt, String resolvedBy) {

    public static final String OPEN = "OPEN", RESOLVED = "RESOLVED";

    public static Issue open(IssueReason reason, String note, String at) {
        return new Issue(OPEN, reason, note, at, null, null, null, null, null);
    }

    public boolean isOpen() {
        return OPEN.equals(status);
    }

    public Issue resolved(IssueDecision decision, String note, String refundRef, String at, String by) {
        return new Issue(RESOLVED, reason, this.note, createdAt, decision, note, refundRef, at, by);
    }

    Issue withoutStaffNames() {
        return new Issue(status, reason, note, createdAt, decision, resolutionNote, refundRef, resolvedAt, null);
    }
}
