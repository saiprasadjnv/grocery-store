package com.grocery.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.Delete;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.Update;

/**
 * All data lives in one DynamoDB table. The partition key (pk) is the kind of record ("PRODUCT",
 * "ORDER", ...) and the sort key (sk) is its ID, so "all products" or "the newest orders" is a
 * single cheap Query. Every change goes through write(), which applies all of its writes or none.
 */
public class Table {
    private final DynamoDbClient db;
    private final String name;

    public Table(String name) {
        this.name = name;
        // The JDK's built-in HTTP client: smaller and quicker to start than the SDK's default.
        this.db = DynamoDbClient.builder().httpClient(UrlConnectionHttpClient.create()).build();
    }

    /** One throwaway read during start-up, so the first real request doesn't pay for connection setup. */
    public void prime() {
        try {
            db.getItem(b -> b.tableName(name).key(key("PRIME", "PRIME")));
        } catch (RuntimeException e) {
            System.err.println("Priming read failed (ignored): " + e.getMessage());
        }
    }

    public <T> T get(String pk, String sk, Class<T> type) {
        var response = db.getItem(b -> b.tableName(name).key(key(pk, sk)).consistentRead(true));
        return response.hasItem() && !response.item().isEmpty() ? Items.read(response.item(), type) : null;
    }

    public <T> List<T> list(String pk, Class<T> type, boolean newestFirst, int max) {
        List<T> out = new ArrayList<>();
        Map<String, AttributeValue> startKey = null;
        do {
            Map<String, AttributeValue> from = startKey;
            QueryResponse page = db.query(b -> b.tableName(name)
                    .keyConditionExpression("pk = :pk")
                    .expressionAttributeValues(Map.of(":pk", AttributeValue.fromS(pk)))
                    .scanIndexForward(!newestFirst)
                    .limit(max - out.size())
                    .exclusiveStartKey(from));
            page.items().forEach(item -> out.add(Items.read(item, type)));
            startKey = page.hasLastEvaluatedKey() && !page.lastEvaluatedKey().isEmpty() ? page.lastEvaluatedKey() : null;
        } while (startKey != null && out.size() < max);
        return out;
    }

    /** Applies every write or none of them. Throws TransactionCanceledException if a condition fails. */
    public void write(List<TransactWriteItem> writes) {
        db.transactWriteItems(b -> b.transactItems(writes));
    }

    public TransactWriteItem put(String pk, String sk, Object record) {
        return put(pk, sk, record, null, null);
    }

    public TransactWriteItem put(String pk, String sk, Object record, String condition, Map<String, Object> values) {
        Map<String, AttributeValue> item = Items.write(record);
        item.putAll(key(pk, sk));
        Put.Builder put = Put.builder().tableName(name).item(item);
        if (condition != null) put.conditionExpression(condition);
        if (values != null && !values.isEmpty()) put.expressionAttributeValues(Items.values(values));
        return TransactWriteItem.builder().put(put.build()).build();
    }

    public TransactWriteItem update(String pk, String sk, String expression, String condition,
                                    Map<String, String> names, Map<String, Object> values) {
        Update.Builder update = Update.builder().tableName(name).key(key(pk, sk)).updateExpression(expression);
        if (condition != null) update.conditionExpression(condition);
        if (names != null && !names.isEmpty()) update.expressionAttributeNames(names);
        if (values != null && !values.isEmpty()) update.expressionAttributeValues(Items.values(values));
        return TransactWriteItem.builder().update(update.build()).build();
    }

    public TransactWriteItem delete(String pk, String sk) {
        return TransactWriteItem.builder().delete(Delete.builder().tableName(name).key(key(pk, sk)).build()).build();
    }

    private static Map<String, AttributeValue> key(String pk, String sk) {
        return Map.of("pk", AttributeValue.fromS(pk), "sk", AttributeValue.fromS(sk));
    }
}
