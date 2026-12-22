package com.grocery.service;

import java.util.List;

import com.grocery.domain.AuditEntry;
import com.grocery.domain.Ids;
import com.grocery.store.Table;

import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;

/** The record of who changed what. An entry is written in the same transaction as the change itself. */
public class AuditLog {
    private static final String KIND = "AUDIT";

    private final Table table;

    public AuditLog(Table table) {
        this.table = table;
    }

    /** A write to include alongside the change being made, so neither can happen without the other. */
    public TransactWriteItem entry(String actor, String action, String target, String detail) {
        String at = Ids.now();
        // The key starts with the time, so entries list in order; the suffix keeps two in one millisecond apart.
        return table.put(KIND, at + "#" + Ids.random(4), new AuditEntry(null, at, actor, action, target, detail));
    }

    public List<AuditEntry> recent() {
        return table.list(KIND, AuditEntry.class, true, 100);
    }
}
