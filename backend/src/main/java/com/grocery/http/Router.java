package com.grocery.http;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.grocery.error.ApiException;

/**
 * Maps "METHOD /path/{placeholder}" to code. Routes added with admin() only run for a signed-in
 * admin and routes added with customer() only for a signed-in customer. API Gateway has already
 * checked the token by then; this is the second lock.
 */
public final class Router {

    @FunctionalInterface
    public interface Action {
        Object handle(Request request);
    }

    public record Result(int status, Object body) {}

    private enum Access { EVERYONE, CUSTOMERS, ADMINS }

    private record Route(String method, List<String> pattern, Access access, Action action) {}

    private final List<Route> routes = new ArrayList<>();

    public Router open(String method, String pattern, Action action) {
        return add(method, pattern, Access.EVERYONE, action);
    }

    public Router customer(String method, String pattern, Action action) {
        return add(method, pattern, Access.CUSTOMERS, action);
    }

    public Router admin(String method, String pattern, Action action) {
        return add(method, pattern, Access.ADMINS, action);
    }

    private Router add(String method, String pattern, Access access, Action action) {
        List<String> segments = Arrays.stream(pattern.split("/")).filter(s -> !s.isEmpty()).toList();
        routes.add(new Route(method, segments, access, action));
        return this;
    }

    public Result dispatch(Request request) {
        boolean pathExists = false;
        for (Route route : routes) {
            Map<String, String> params = match(route.pattern(), request.path());
            if (params == null) continue;
            pathExists = true;
            if (!route.method().equals(request.method())) continue;
            boolean allowed = switch (route.access()) {
                case EVERYONE -> true;
                case CUSTOMERS -> request.customer() != null;
                case ADMINS -> request.admin() != null;
            };
            if (!allowed) throw new ApiException(401, "Please sign in.");
            request.params(params);
            Object body = route.action().handle(request);
            return body instanceof Created created ? new Result(201, created.body()) : new Result(200, body);
        }
        throw pathExists ? new ApiException(405, "Method not allowed.") : new ApiException(404, "Not found.");
    }

    private static Map<String, String> match(List<String> pattern, List<String> path) {
        if (pattern.size() != path.size()) return null;
        Map<String, String> params = new HashMap<>();
        for (int i = 0; i < pattern.size(); i++) {
            String expected = pattern.get(i), actual = path.get(i);
            if (expected.startsWith("{") && expected.endsWith("}")) params.put(expected.substring(1, expected.length() - 1), actual);
            else if (!expected.equals(actual)) return null;
        }
        return params;
    }
}
