package com.grocery.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.grocery.domain.Account;
import com.grocery.error.ApiException;

class RouterTest {
    private final Router router = new Router()
            .open("GET", "/products", r -> "catalog")
            .open("POST", "/orders", r -> new Created("order"))
            .open("POST", "/orders/lookup", r -> "lookup")
            .open("POST", "/orders/{id}/issues", r -> "issue for " + r.param("id"))
            .customer("GET", "/account/orders", r -> "orders of " + r.customer().email())
            .admin("GET", "/admin/orders", r -> "orders for " + r.admin())
            .admin("PATCH", "/admin/orders/{id}/status", r -> r.param("id") + " by " + r.admin());

    private static final Caller SHOPPER = Caller.customer(new Account("account-1", "asha@example.com"));

    private static Request request(String method, String path, String admin) {
        return request(method, path, admin == null ? Caller.ANONYMOUS : Caller.admin(admin));
    }

    private static Request request(String method, String path, Caller caller) {
        List<String> segments = Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).toList();
        return new Request(method, segments, Map.of(), null, caller);
    }

    @Test
    void matchesLiteralPathsAndPlaceholders() {
        assertEquals(new Router.Result(200, "catalog"), router.dispatch(request("GET", "/products", (String) null)));
        assertEquals("lookup", router.dispatch(request("POST", "/orders/lookup", (String) null)).body());
        assertEquals("issue for GR-1", router.dispatch(request("POST", "/orders/GR-1/issues", (String) null)).body());
    }

    @Test
    void createdAnswers201() {
        assertEquals(new Router.Result(201, "order"), router.dispatch(request("POST", "/orders", (String) null)));
    }

    @Test
    void unknownPathIs404AndWrongMethodIs405() {
        assertEquals(404, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/nothing", (String) null))).status);
        assertEquals(404, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/products/extra", (String) null))).status);
        assertEquals(405, assertThrows(ApiException.class, () -> router.dispatch(request("DELETE", "/products", (String) null))).status);
    }

    @Test
    void adminRoutesNeedASignedInAdmin() {
        assertEquals(401, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/admin/orders", (String) null))).status);
        assertEquals("orders for owner@example.com", router.dispatch(request("GET", "/admin/orders", "owner@example.com")).body());
        assertEquals("GR-9 by owner@example.com",
                router.dispatch(request("PATCH", "/admin/orders/GR-9/status", "owner@example.com")).body());
    }

    @Test
    void customerRoutesNeedASignedInCustomer() {
        assertEquals(401, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/account/orders", (String) null))).status);
        assertEquals("orders of asha@example.com", router.dispatch(request("GET", "/account/orders", SHOPPER)).body());
    }

    @Test
    void aCustomerIsNotAnAdminAndAnAdminIsNotACustomer() {
        assertEquals(401, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/admin/orders", SHOPPER))).status);
        assertEquals(401, assertThrows(ApiException.class, () -> router.dispatch(request("GET", "/account/orders", "owner@example.com"))).status);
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

    @Test
    void aCallCanAllowALongerBodyThanUsual() {
        record Upload(String data) {}
        String picture = "A".repeat(400_000); // about the size of a real photo, as base64 text
        Request request = new Request("POST", List.of("x"), Map.of(), "{\"data\":\"" + picture + "\"}", null);

        assertEquals(413, assertThrows(ApiException.class, () -> request.body(Upload.class)).status);
        assertEquals(picture, request.body(Upload.class, 2_000_000).data());
        assertEquals(413, assertThrows(ApiException.class, () -> request.body(Upload.class, 300_000)).status);
    }
}
