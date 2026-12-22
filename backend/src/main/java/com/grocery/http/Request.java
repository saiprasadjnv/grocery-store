package com.grocery.http;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.grocery.domain.Account;
import com.grocery.error.ApiException;

/** One API call, independent of how it reached us (API Gateway today). */
public final class Request {
    /** Request bodies are small JSON documents. Anything longer is refused without being read. */
    private static final int MAX_BODY_CHARS = 20_000;

    private final String method;
    private final List<String> path;
    private final Map<String, String> query;
    private final String body;
    private final Caller caller;
    private Map<String, String> params = Map.of();

    /**
     * @param path   the path split on "/", without the leading "api" (so /api/orders/x is [orders, x])
     * @param caller who is signed in, or Caller.ANONYMOUS
     */
    public Request(String method, List<String> path, Map<String, String> query, String body, Caller caller) {
        this.method = method;
        this.path = List.copyOf(path);
        this.query = query == null ? Map.of() : query;
        this.body = body;
        this.caller = caller == null ? Caller.ANONYMOUS : caller;
    }

    public String method() {
        return method;
    }

    public List<String> path() {
        return path;
    }

    /** The signed-in admin's email, or null if the caller is not an admin. */
    public String admin() {
        return caller.admin();
    }

    /** The signed-in customer's account, or null if the caller is not a signed-in customer. */
    public Account customer() {
        return caller.customer();
    }

    public String query(String name) {
        return query.get(name);
    }

    /** A {placeholder} from the route pattern. */
    public String param(String name) {
        return params.get(name);
    }

    void params(Map<String, String> params) {
        this.params = params;
    }

    public <T> T body(Class<T> type) {
        return body(type, MAX_BODY_CHARS);
    }

    /** For the few calls that carry more than a small JSON document, such as a picture upload. */
    public <T> T body(Class<T> type, int maxChars) {
        if (body == null || body.isBlank()) throw new ApiException(400, "A JSON body is required.");
        if (body.length() > maxChars) throw new ApiException(413, "The request is too large.");
        try {
            T value = Json.MAPPER.readValue(body, type);
            if (value == null) throw new ApiException(400, "A JSON body is required.");
            return value;
        } catch (JsonMappingException e) {
            String field = e.getPath().isEmpty() ? null : e.getPath().get(e.getPath().size() - 1).getFieldName();
            throw new ApiException(400, field == null ? "The request body is not valid." : "'" + field + "' has an invalid value.");
        } catch (JsonProcessingException e) {
            throw new ApiException(400, "The request body is not valid JSON.");
        }
    }
}
