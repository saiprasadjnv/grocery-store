package com.grocery;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse;
import com.grocery.error.ApiException;
import com.grocery.http.Json;
import com.grocery.http.Request;
import com.grocery.http.Router;
import com.grocery.http.StaticSite;
import com.grocery.service.AuditLog;
import com.grocery.service.CatalogService;
import com.grocery.service.CheckoutService;
import com.grocery.service.DeliveryService;
import com.grocery.service.OrderService;
import com.grocery.store.Table;

import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * The Lambda entry point. One function answers everything: addresses under /api go to the API,
 * anything else is the website. It is built once at start-up; with SnapStart that start-up is
 * captured and reused, so customers don't wait for Java to warm up.
 */
public class Handler implements RequestHandler<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> {
    private static final Map<String, String> JSON_HEADERS =
            Map.of("Content-Type", "application/json; charset=utf-8", "Cache-Control", "no-store");

    private final Router router;
    private final StaticSite site;

    public Handler() {
        Table table = new Table(System.getenv("TABLE_NAME"));
        AuditLog audit = new AuditLog(table);
        CatalogService catalog = new CatalogService(table, audit);
        DeliveryService delivery = new DeliveryService(table, audit);
        CheckoutService checkout = new CheckoutService(table, catalog, delivery);
        OrderService orders = new OrderService(table, catalog, audit);
        this.router = ApiRoutes.create(catalog, delivery, checkout, orders, audit);
        this.site = new StaticSite(System.getenv("AWS_REGION"), System.getenv("USER_POOL_CLIENT_ID"));
        table.prime();
        site.prime();
    }

    @Override
    public APIGatewayV2HTTPResponse handleRequest(APIGatewayV2HTTPEvent event, Context context) {
        String method = event.getRequestContext().getHttp().getMethod();
        String path = event.getRawPath() == null ? "/" : event.getRawPath();
        if (!path.equals("/api") && !path.startsWith("/api/")) return website(method, path, event);
        try {
            Router.Result result = router.dispatch(request(method, path, event));
            return json(result.status(), result.body());
        } catch (ApiException e) {
            Map<String, Object> body = new LinkedHashMap<>(e.details);
            body.put("message", e.getMessage());
            return json(e.status, body);
        } catch (DynamoDbException e) {
            context.getLogger().log("Database error on " + method + " " + path + ": " + stackTrace(e));
            return json(503, Map.of("message", "We're busy right now. Please try again in a moment."));
        } catch (RuntimeException e) {
            context.getLogger().log("Unexpected error on " + method + " " + path + ": " + stackTrace(e));
            return json(500, Map.of("message", "Something went wrong on our side. Please try again."));
        }
    }

    private APIGatewayV2HTTPResponse website(String method, String path, APIGatewayV2HTTPEvent event) {
        String acceptEncoding = event.getHeaders() == null ? "" : event.getHeaders().getOrDefault("accept-encoding", "");
        StaticSite.Reply reply = site.serve(method, path, acceptEncoding.contains("gzip"));
        return APIGatewayV2HTTPResponse.builder()
                .withStatusCode(reply.status())
                .withHeaders(reply.headers())
                .withBody(reply.body())
                .withIsBase64Encoded(reply.base64())
                .build();
    }

    private static Request request(String method, String path, APIGatewayV2HTTPEvent event) {
        List<String> segments = Arrays.stream(path.split("/")).filter(s -> !s.isEmpty()).skip(1).toList();
        String body = event.getBody();
        if (body != null && event.getIsBase64Encoded()) body = new String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8);
        return new Request(method, segments, event.getQueryStringParameters(), body, signedInAdmin(event));
    }

    /** The admin's email from the Cognito token that API Gateway verified, or null if there was none. */
    private static String signedInAdmin(APIGatewayV2HTTPEvent event) {
        var authorizer = event.getRequestContext().getAuthorizer();
        Map<String, String> claims = authorizer == null || authorizer.getJwt() == null ? null : authorizer.getJwt().getClaims();
        if (claims == null || claims.get("sub") == null) return null;
        return claims.getOrDefault("email", claims.getOrDefault("cognito:username", claims.get("sub")));
    }

    private static APIGatewayV2HTTPResponse json(int status, Object body) {
        String json;
        try {
            json = Json.MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            status = 500;
            json = "{\"message\":\"Something went wrong on our side.\"}";
        }
        return APIGatewayV2HTTPResponse.builder().withStatusCode(status).withHeaders(JSON_HEADERS).withBody(json).build();
    }

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
