package com.grocery;

import java.util.List;
import java.util.Map;

import com.grocery.domain.Inputs.AreaDetails;
import com.grocery.domain.Inputs.IssueReport;
import com.grocery.domain.Inputs.IssueResolution;
import com.grocery.domain.Inputs.OrderLookup;
import com.grocery.domain.Inputs.PictureOrder;
import com.grocery.domain.Inputs.PictureUpload;
import com.grocery.domain.Inputs.PlaceOrder;
import com.grocery.domain.Inputs.ProductDetails;
import com.grocery.domain.Inputs.QuoteRequest;
import com.grocery.domain.Inputs.StatusChange;
import com.grocery.domain.Inputs.StockChange;
import com.grocery.domain.PictureFile;
import com.grocery.http.Created;
import com.grocery.http.Router;
import com.grocery.service.AuditLog;
import com.grocery.service.CatalogService;
import com.grocery.service.CheckoutService;
import com.grocery.service.DeliveryService;
import com.grocery.service.OrderService;

/** The API in one place: every address the backend answers, and what it does. All are under /api. */
final class ApiRoutes {
    private ApiRoutes() {}

    static Router create(CatalogService catalog, DeliveryService delivery, CheckoutService checkout,
                         OrderService orders, AuditLog audit) {
        return new Router()
                // ---- Open to everyone
                .open("GET", "/health", r -> Map.of("ok", true))
                .open("GET", "/products", r -> products(catalog, false, r.query("category"), r.query("q")))
                .open("GET", "/serviceability/{pin}", r -> delivery.check(r.param("pin")))
                .open("POST", "/checkout/quote", r -> checkout.quote(r.body(QuoteRequest.class)))
                // A guest order: no account, so it can only be found again by its order ID.
                .open("POST", "/orders", r -> placed(checkout.placeOrder(r.body(PlaceOrder.class), null)))
                // The order ID travels in the body, not the address, so it stays out of access logs.
                .open("POST", "/orders/lookup", r -> orders.track(r.body(OrderLookup.class).orderId()))
                .open("POST", "/orders/{id}/issues", r -> orders.raiseIssue(r.param("id"), r.body(IssueReport.class)))
                // TODO(payments): .open("POST", "/payments/webhook", ...) for the payment gateway's
                // notifications. See PaymentGateway.java.

                // ---- Signed-in customers only
                .customer("GET", "/account/orders", r -> items(orders.forAccount(r.customer())))
                .customer("POST", "/account/orders", r -> placed(checkout.placeOrder(r.body(PlaceOrder.class), r.customer())))
                .customer("GET", "/account/orders/{id}", r -> orders.ownedBy(r.param("id"), r.customer()))
                .customer("POST", "/account/orders/{id}/issues", r -> orders.raiseIssue(r.param("id"), r.body(IssueReport.class), r.customer()))

                // ---- Signed-in admins only
                .admin("GET", "/admin/products", r -> products(catalog, true, r.query("category"), r.query("q")))
                .admin("POST", "/admin/products", r -> new Created(catalog.save(null, r.body(ProductDetails.class), r.admin())))
                .admin("PUT", "/admin/products/{id}", r -> catalog.save(r.param("id"), r.body(ProductDetails.class), r.admin()))
                .admin("POST", "/admin/products/{id}/stock", r -> catalog.adjustStock(r.param("id"), r.body(StockChange.class), r.admin()))
                // Pictures: add one (the file travels as base64 text), then set their order or drop some.
                .admin("POST", "/admin/products/{id}/pictures", r -> new Created(catalog.addPicture(r.param("id"), r.body(PictureUpload.class, PictureFile.MAX_REQUEST_CHARS), r.admin())))
                .admin("PUT", "/admin/products/{id}/pictures", r -> catalog.arrangePictures(r.param("id"), r.body(PictureOrder.class), r.admin()))
                .admin("GET", "/admin/orders", r -> items(orders.list(r.query("status"))))
                .admin("PATCH", "/admin/orders/{id}/status", r -> orders.changeStatus(r.param("id"), r.body(StatusChange.class), r.admin()))
                .admin("PATCH", "/admin/orders/{id}/issue", r -> orders.resolveIssue(r.param("id"), r.body(IssueResolution.class), r.admin()))
                .admin("GET", "/admin/pins", r -> items(delivery.areas()))
                .admin("PUT", "/admin/pins/{pin}", r -> delivery.save(r.param("pin"), r.body(AreaDetails.class), r.admin()))
                .admin("DELETE", "/admin/pins/{pin}", r -> delivery.remove(r.param("pin"), r.admin()))
                .admin("GET", "/admin/audit", r -> items(audit.recent()));
    }

    /** 201 for a new order; 200 with the original order when the same request arrives again. */
    private static Object placed(CheckoutService.Placed placed) {
        return placed.created() ? new Created(placed.order()) : placed.order();
    }

    private static Map<String, Object> items(List<?> list) {
        return Map.of("items", list);
    }

    /**
     * Products, plus where their pictures are served from. A product lists picture file names;
     * a picture's address is pictureBase, a slash, and the file name.
     */
    private static Map<String, Object> products(CatalogService catalog, boolean includeHidden, String category, String search) {
        return Map.of("items", catalog.list(category, search, includeHidden), "pictureBase", catalog.pictureBase());
    }
}
