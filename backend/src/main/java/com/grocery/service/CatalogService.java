package com.grocery.service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.grocery.domain.Ids;
import com.grocery.domain.Inputs.ProductDetails;
import com.grocery.domain.Inputs.StockChange;
import com.grocery.domain.Product;
import com.grocery.domain.Validate;
import com.grocery.error.ApiException;
import com.grocery.store.Table;

import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** Products and their stock. */
public class CatalogService {
    private static final String KIND = "PRODUCT";
    private static final int MAX_PRODUCTS = 1000;

    private final Table table;
    private final AuditLog audit;

    public CatalogService(Table table, AuditLog audit) {
        this.table = table;
        this.audit = audit;
    }

    /** Products for the shop (or, with includeHidden, for the admin screen), sorted for display. */
    public List<Product> list(String category, String search, boolean includeHidden) {
        String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        return all().stream()
                .filter(p -> includeHidden || p.active())
                .filter(p -> category == null || category.isBlank() || category.equals(p.category()))
                .filter(p -> needle.isEmpty() || p.title().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(Comparator.comparing(Product::category).thenComparing(Product::title))
                .toList();
    }

    public Map<String, Product> byId() {
        return all().stream().collect(Collectors.toMap(Product::id, Function.identity()));
    }

    private List<Product> all() {
        return table.list(KIND, Product.class, false, MAX_PRODUCTS);
    }

    /** Creates a product (id == null) or replaces an existing one. */
    public Product save(String id, ProductDetails in, String actor) {
        Product existing = id == null ? null : table.get(KIND, id, Product.class);
        if (id != null && existing == null) throw new ApiException(404, "Product not found.");

        String imageUrl = Validate.optionalText(in.imageUrl(), "imageUrl", 300);
        if (!imageUrl.isEmpty() && !imageUrl.startsWith("https://"))
            throw new ApiException(400, "The photo link must start with https://");
        Product product = new Product(
                id != null ? id : "p-" + Ids.random(8).toLowerCase(Locale.ROOT),
                Validate.text(in.sku(), "sku", 1, 32),
                Validate.text(in.title(), "title", 1, 80),
                Validate.text(in.category(), "category", 1, 40),
                Validate.text(in.unit(), "unit", 1, 20),
                Validate.whole(in.price(), "price", 1, 10_000_000),
                Validate.whole(in.stock(), "stock", 0, 1_000_000),
                in.active() == null || in.active(),
                Validate.optionalText(in.emoji(), "emoji", 8),
                imageUrl,
                Ids.now());

        TransactWriteItem put;
        TransactWriteItem log;
        if (existing == null) {
            put = table.put(KIND, product.id(), product, "attribute_not_exists(pk)", null);
            log = audit.entry(actor, "PRODUCT_CREATED", product.id(),
                    product.title() + ", stock " + product.stock() + ", price " + product.price());
        } else {
            // Only save if stock is still what the admin saw: an order may have come in meanwhile.
            put = table.put(KIND, product.id(), product, "stock = :seen", Map.of(":seen", existing.stock()));
            log = audit.entry(actor, "PRODUCT_UPDATED", product.id(), product.title() + ": " + changes(existing, product));
        }
        try {
            table.write(List.of(put, log));
        } catch (TransactionCanceledException e) {
            throw new ApiException(409, "Stock changed while you were editing, probably because an order came in. Reload and try again.");
        }
        return product;
    }

    /**
     * Adds to or takes from a product's stock: a delivery arrived, items were damaged, a recount.
     * The change is applied to whatever the stock is at that moment, so it is safe while orders
     * are coming in, unlike editing the product, which sets an absolute number.
     */
    public Product adjustStock(String id, StockChange in, String actor) {
        Product product = table.get(KIND, id, Product.class);
        if (product == null) throw new ApiException(404, "Product not found.");
        long change = Validate.whole(in.change(), "change", -1_000_000, 1_000_000);
        if (change == 0) throw new ApiException(400, "'change' must not be zero.");
        String reason = Validate.optionalText(in.reason(), "reason", 100);

        String detail = product.title() + ": stock " + (change > 0 ? "+" : "") + change + (reason.isEmpty() ? "" : " (" + reason + ")");
        try {
            table.write(List.of(
                    table.update(KIND, id, "SET stock = stock + :change, updatedAt = :now",
                            "attribute_exists(pk) AND stock >= :needed AND stock <= :room", null,
                            Map.of(":change", change, ":now", Ids.now(), ":needed", Math.max(0, -change), ":room", 1_000_000 - Math.max(0, change))),
                    audit.entry(actor, "STOCK_ADJUSTED", id, detail)));
        } catch (TransactionCanceledException e) {
            Product now = table.get(KIND, id, Product.class);
            throw new ApiException(409, now == null ? "This product no longer exists."
                    : "Stock is " + now.stock() + " now, so it can't be changed by " + change + ".");
        }
        return table.get(KIND, id, Product.class);
    }

    /** A write that takes stock for an order. It fails if the product is hidden or there isn't enough left. */
    public TransactWriteItem takeStock(String productId, int qty, String at) {
        return table.update(KIND, productId, "SET stock = stock - :q, updatedAt = :now",
                "#active = :yes AND stock >= :q", Map.of("#active", "active"),
                Map.of(":q", qty, ":now", at, ":yes", true));
    }

    /** A write that puts stock back when an order is cancelled. */
    public TransactWriteItem returnStock(String productId, int qty) {
        return table.update(KIND, productId, "ADD stock :q", "attribute_exists(pk)", null, Map.of(":q", qty));
    }

    private static String changes(Product before, Product after) {
        String diff = Stream.of(
                        change("sku", before.sku(), after.sku()),
                        change("name", before.title(), after.title()),
                        change("category", before.category(), after.category()),
                        change("unit", before.unit(), after.unit()),
                        change("price", before.price(), after.price()),
                        change("stock", before.stock(), after.stock()),
                        change("visible", before.active(), after.active()))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.joining(", "));
        return diff.isEmpty() ? "no changes" : diff;
    }

    private static String change(String label, Object before, Object after) {
        return before.equals(after) ? "" : label + " " + before + " → " + after;
    }
}
