package com.grocery.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.grocery.error.ApiException;

class RouterTest {
    private final Router router = new Router()
            .open("GET", "/products", r -> "catalog")
            .open("POST", "/orders", r -> new Created("order"))
            .open("POST", "/orders/lookup", r -> "lookup")
            .open("POST", "/orders/{id}/issues", r -> "issue for " + r.param("id"))
            .admin("GET", "/admin/orders", r -> "orders for " + r.admin())
            .admin("PATCH", "/admin/orders/{id}/status", r -> r.param("id") + " by " + r.admin());

    private static Request request(String method, String path, String admin) {
        List<String> segments = Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).toList();
        return new Request(method, segments, Map.of(), null, admin);
    }

    @Test
    void matchesLiteralPathsAndPlaceholders() {
        assertEquals(new Router.Result(200, "catalog"), router.dispatch(request("GET", "/products", null)));
        assertEquals("lookup", router.dispatch(request("POST", "/orders/lookup", null)).body());
        assertEquals("issue for GR-1", router.dispatch(request("POST", "/orders/GR-1/issues", null)).body());
    }

    @Test
    void createdAnswers201() {
        assertEquals(new Router.Result(201, "order"), router.dispatch(request("POST", "/orders", null)));
    }

    @Test
    void unknownPathIs404AndWrongMethodIs405() {
        assertEquals(404, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/nothing", null))).status);
        assertEquals(404, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/products/extra", null))).status);
        assertEquals(405, assertThrows(ApiException.class, () -> router.dispatch(request("DELETE", "/products", null))).status);
    }

    @Test
    void adminRoutesNeedASignedInAdmin() {
        assertEquals(401, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/admin/orders", null))).status);
        assertEquals("orders for owner@example.com", router.dispatch(request("GET", "/admin/orders", "owner@example.com")).body());
        assertEquals("GR-9 by owner@example.com",
                router.dispatch(request("PATCH", "/admin/orders/GR-9/status", "owner@example.com")).body());
    }

    @Test
    void bodyIsParsedStrictly() {
        record Line(String productId, Integer qty) {}
        Request good = new Request("POST", List.of("x"), Map.of(), "{\"productId\":\"p-1\",\"qty\":2,\"extra\":true}", null);
        assertEquals(new Line("p-1", 2), good.body(Line.class));

        for (String bad : new String[] {null, "", "not json", "{\"qty\":\"2\"}", "{\"qty\":1.5}", "x".repeat(30_000)}) {
            Request request = new Request("POST", List.of("x"), Map.of(), bad, null);
            ApiException e = assertThrows(ApiException.class, () -> request.body(Line.class), String.valueOf(bad));
            assertEquals(bad != null && bad.length() > 20_000 ? 413 : 400, e.status);
        }
    }
}
