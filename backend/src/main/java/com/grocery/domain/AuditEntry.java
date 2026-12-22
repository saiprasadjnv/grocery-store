package com.grocery.domain;

/** A record of a change made by an admin. */
public record AuditEntry(String id, String at, String actor, String action, String target, String detail) {
}
