package com.grocery.service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.grocery.domain.Ids;
import com.grocery.domain.Inputs.PictureOrder;
import com.grocery.domain.Inputs.PictureUpload;
import com.grocery.domain.Inputs.ProductDetails;
import com.grocery.domain.Inputs.StockChange;
import com.grocery.domain.PictureFile;
import com.grocery.domain.Product;
import com.grocery.domain.Validate;
import com.grocery.error.ApiException;
import com.grocery.store.PictureStore;
import com.grocery.store.Table;

import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** Products, their stock and their pictures. */
public class CatalogService {
    private static final String KIND = "PRODUCT";
    private static final int MAX_PRODUCTS = 1000;
    public static final int MAX_PICTURES = 8;

    private final Table table;
    private final AuditLog audit;
    private final PictureStore pictures;

    public CatalogService(Table table, AuditLog audit, PictureStore pictures) {
        this.table = table;
        this.audit = audit;
        this.pictures = pictures;
    }

    /** Where pictures are served from: a picture's address is this, a slash, and its file name. */
    public String pictureBase() {
        return pictures.baseUrl();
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
                Ids.now(),
                existing == null ? null : existing.pictures()); // pictures are managed separately, below

        TransactWriteItem put;
        TransactWriteItem log;
        if (existing == null) {
            put = table.put(KIND, product.id(), product, "attribute_not_exists(pk)", null);
            log = audit.entry(actor, "PRODUCT_CREATED", product.id(),
                    product.title() + ", stock " + product.stock() + ", price " + product.price());
        } else {
            // Only save if stock and pictures are still as they were a moment ago: an order may
            // have come in, or a picture been added, and replacing the record would undo that.
            put = existing.pictures() == null
                    ? table.put(KIND, product.id(), product, "stock = :seen AND attribute_not_exists(pictures)", Map.of(":seen", existing.stock()))
                    : table.put(KIND, product.id(), product, "stock = :seen AND pictures = :pictures",
                            Map.of(":seen", existing.stock(), ":pictures", existing.pictures()));
            log = audit.entry(actor, "PRODUCT_UPDATED", product.id(), product.title() + ": " + changes(existing, product));
        }
        try {
            table.write(List.of(put, log));
        } catch (TransactionCanceledException e) {
            throw new ApiException(409, "This product changed while you were editing, probably because an order came in. Reload and try again.");
        }
        return product;
    }

    /**
     * Adds a picture to the end of a product's pictures. The file is checked first (size, and that
     * it really is an image), saved under a new name, and only then linked to the product.
     */
    public Product addPicture(String id, PictureUpload in, String actor) {
        Product product = find(id);
        if (product.pictureList().size() >= MAX_PICTURES) throw tooManyPictures();
        PictureFile file = PictureFile.decode(in.data());

        String fileName = id + "-" + Ids.random(10).toLowerCase(Locale.ROOT) + "." + file.type().extension();
        pictures.save(fileName, file);
        try {
            table.write(List.of(
                    table.update(KIND, id, "SET pictures = list_append(if_not_exists(pictures, :none), :added), updatedAt = :now",
                            "attribute_exists(pk) AND (attribute_not_exists(pictures) OR size(pictures) < :max)", null,
                            Map.of(":none", List.of(), ":added", List.of(fileName), ":now", Ids.now(), ":max", MAX_PICTURES)),
                    audit.entry(actor, "PICTURE_ADDED", id, product.title() + ": picture added")));
        } catch (TransactionCanceledException e) {
            pictures.delete(fileName); // not linked to anything, so don't leave it behind
            throw tooManyPictures();
        }
        return find(id);
    }

    /**
     * Sets the order a product's pictures are shown in. The list must be made of the product's
     * current pictures; any that are left out are removed, and their files deleted.
     */
    public Product arrangePictures(String id, PictureOrder in, String actor) {
        Product product = find(id);
        List<String> current = product.pictureList();
        List<String> wanted = in.pictures();
        if (wanted == null) throw new ApiException(400, "'pictures' is required: the product's pictures in the order to show them.");
        if (wanted.stream().distinct().count() != wanted.size() || !current.containsAll(wanted))
            throw new ApiException(400, "'pictures' must list this product's own pictures, each once.");
        if (wanted.equals(current)) return product;

        List<String> removed = current.stream().filter(name -> !wanted.contains(name)).toList();
        String what = removed.isEmpty() ? "pictures reordered"
                : removed.size() == 1 ? "1 picture removed" : removed.size() + " pictures removed";
        try {
            table.write(List.of(
                    // Only if the pictures are still what this request started from.
                    table.update(KIND, id, "SET pictures = :wanted, updatedAt = :now", "pictures = :seen", null,
                            Map.of(":wanted", wanted, ":seen", current, ":now", Ids.now())),
                    audit.entry(actor, "PICTURES_CHANGED", id, product.title() + ": " + what)));
        } catch (TransactionCanceledException e) {
            throw new ApiException(409, "The pictures changed while you were arranging them. Reload and try again.");
        }
        removed.forEach(pictures::delete);
        return find(id);
    }

    private Product find(String id) {
        Product product = table.get(KIND, id, Product.class);
        if (product == null) throw new ApiException(404, "Product not found.");
        return product;
    }

    private static ApiException tooManyPictures() {
        return new ApiException(409, "A product can have at most " + MAX_PICTURES + " pictures. Remove one first.");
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
