package com.grocery.store;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.grocery.http.Json;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * Converts between our records and DynamoDB's attribute format. A record's "id" is not stored as an
 * attribute: it is the item's sort key.
 */
public final class Items {
    private Items() {}

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    public static Map<String, AttributeValue> write(Object record) {
        Map<String, AttributeValue> item = new HashMap<>();
        Json.MAPPER.convertValue(record, MAP).forEach((name, value) -> {
            if (!name.equals("id") && value != null) item.put(name, attribute(value));
        });
        return item;
    }

    public static <T> T read(Map<String, AttributeValue> item, Class<T> type) {
        Map<String, Object> plain = new LinkedHashMap<>();
        item.forEach((name, value) -> {
            if (!name.equals("pk") && !name.equals("sk")) plain.put(name, plain(value));
        });
        plain.put("id", item.get("sk").s());
        return Json.MAPPER.convertValue(plain, type);
    }

    /** Values for the ":name" placeholders of an expression. Records and enums are allowed. */
    public static Map<String, AttributeValue> values(Map<String, Object> values) {
        Map<String, AttributeValue> out = new HashMap<>();
        values.forEach((name, value) -> out.put(name, attribute(Json.MAPPER.convertValue(value, Object.class))));
        return out;
    }

    private static AttributeValue attribute(Object o) {
        if (o == null) return AttributeValue.fromNul(true);
        if (o instanceof String s) return AttributeValue.fromS(s);
        if (o instanceof Boolean b) return AttributeValue.fromBool(b);
        if (o instanceof Number n) return AttributeValue.fromN(n.toString());
        if (o instanceof Map<?, ?> m) {
            Map<String, AttributeValue> out = new LinkedHashMap<>();
            m.forEach((k, v) -> {
                if (v != null) out.put(String.valueOf(k), attribute(v));
            });
            return AttributeValue.fromM(out);
        }
        if (o instanceof Collection<?> c) return AttributeValue.fromL(c.stream().map(Items::attribute).toList());
        throw new IllegalArgumentException("Cannot store a " + o.getClass().getName());
    }

    private static Object plain(AttributeValue a) {
        if (a.s() != null) return a.s();
        if (a.n() != null) {
            String n = a.n();
            return n.contains(".") || n.contains("E") || n.contains("e") ? (Object) Double.valueOf(n) : (Object) Long.valueOf(n);
        }
        if (a.bool() != null) return a.bool();
        if (a.hasM()) {
            Map<String, Object> out = new LinkedHashMap<>();
            a.m().forEach((k, v) -> out.put(k, plain(v)));
            return out;
        }
        if (a.hasL()) return new ArrayList<>(a.l().stream().map(Items::plain).toList());
        return null;
    }
}
