package com.grocery.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.grocery.domain.Account;
import com.grocery.domain.HistoryEntry;
import com.grocery.domain.Ids;
import com.grocery.domain.Inputs.IssueReport;
import com.grocery.domain.Inputs.IssueResolution;
import com.grocery.domain.Inputs.StatusChange;
import com.grocery.domain.Issue;
import com.grocery.domain.IssueDecision;
import com.grocery.domain.IssueReason;
import com.grocery.domain.Order;
import com.grocery.domain.OrderLine;
import com.grocery.domain.OrderStatus;
import com.grocery.domain.Validate;
import com.grocery.error.ApiException;
import com.grocery.store.Table;

import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** Order tracking for customers, and the fulfilment workflow for admins. */
public class OrderService {
    static final String KIND = "ORDER";
    /** The table's index that groups orders by the account that placed them (see infra/lib/constructs/database.ts). */
    private static final String BY_ACCOUNT = "byAccount";
    private static final int MAX_LISTED = 200;
    private static final int MAX_PER_ACCOUNT = 50;
    /** "status" and "history" are reserved words in DynamoDB expressions, so they need aliases. */
    private static final Map<String, String> NAMES = Map.of("#status", "status", "#history", "history");

    private final Table table;
    private final CatalogService catalog;
    private final AuditLog audit;

    public OrderService(Table table, CatalogService catalog, AuditLog audit) {
        this.table = table;
        this.catalog = catalog;
        this.audit = audit;
    }

    /**
     * Tracking by order ID alone, which is all a guest has. The ID is long and random, so it can't
     * be guessed, and the answer leaves out the address and most of the name and phone number.
     */
    public Order track(String typedOrderId) {
        String orderId = Ids.orderId(typedOrderId);
        Order order = orderId == null ? null : table.get(KIND, orderId, Order.class);
        if (order == null) throw new ApiException(404, "We couldn't find an order with that ID. Check it and try again.");
        return order.forTracking();
    }

    /** A signed-in customer's own orders, newest first. */
    public List<Order> forAccount(Account account) {
        return table.listByIndex(BY_ACCOUNT, "accountId", account.id(), Order.class, true, MAX_PER_ACCOUNT).stream()
                .map(Order::forCustomer)
                .toList();
    }

    /** One of a signed-in customer's own orders, in full. Someone else's order looks the same as a missing one. */
    public Order ownedBy(String orderId, Account account) {
        return owned(orderId, account).forCustomer();
    }

    private Order owned(String orderId, Account account) {
        Order order = table.get(KIND, orderId, Order.class);
        if (order == null || !order.belongsTo(account)) throw new ApiException(404, "Order not found.");
        return order;
    }

    /** The newest orders first, optionally only those in one status. */
    public List<Order> list(String status) {
        return table.list(KIND, Order.class, true, MAX_LISTED).stream()
                .filter(o -> status == null || status.isBlank() || o.status().name().equals(status))
                .toList();
    }

    public Order changeStatus(String orderId, StatusChange in, String actor) {
        Order order = find(orderId);
        OrderStatus from = order.status();
        OrderStatus to = Validate.oneOf(OrderStatus.class, in.status(), "status");
        if (!from.canMoveTo(to))
            throw new ApiException(409, "An order that is " + from + " cannot be changed to " + to + ".");
        String note = Validate.optionalText(in.note(), "note", 300);
        String at = Ids.now();

        StringBuilder set = new StringBuilder("SET #status = :to, updatedAt = :now, #history = list_append(#history, :entry)");
        Map<String, Object> values = new HashMap<>();
        values.put(":from", from);
        values.put(":to", to);
        values.put(":now", at);
        values.put(":entry", List.of(new HistoryEntry(at, to, actor, note.isEmpty() ? null : note)));
        String detail = from + " → " + to;

        if (to == OrderStatus.DISPATCHED) {
            // The courier is booked by hand for now, so the admin records who has the parcel and
            // its tracking number, which links the shipment to this order. The customer sees both.
            //
            // TODO(courier): what is still missing here, in the order worth doing it:
            //   1. Let an admin correct the courier or tracking number after dispatch, e.g. a new
            //      PATCH /admin/orders/{id}/tracking that sets both and writes an audit entry.
            //   2. Store a tracking link per courier and show it to the customer as a link.
            //   3. Book the courier through its API (Shiprocket, Delhivery, ...) so the tracking
            //      number is filled in automatically and status updates arrive by webhook.
            String courier = Validate.text(in.courier(), "courier", 2, 60);
            String trackingRef = Validate.text(in.trackingRef(), "trackingRef", 2, 60);
            set.append(", courier = :courier, trackingRef = :ref");
            values.put(":courier", courier);
            values.put(":ref", trackingRef);
            detail += " via " + courier + " (" + trackingRef + ")";
        }
        if (to == OrderStatus.DELIVERED || to == OrderStatus.CANCELLED) {
            set.append(", paymentStatus = :pay");
            values.put(":pay", to == OrderStatus.DELIVERED ? Order.PAYMENT_PAID : Order.PAYMENT_VOID);
        }

        List<TransactWriteItem> writes = new ArrayList<>();
        // "#status = :from" makes this fail, rather than overwrite, if another admin got there first.
        writes.add(table.update(KIND, order.id(), set.toString(), "#status = :from", NAMES, values));
        if (to == OrderStatus.CANCELLED && from.stockReturnsOnCancel()) {
            for (OrderLine line : order.items()) writes.add(catalog.returnStock(line.productId(), line.qty()));
            detail += ", stock returned";
        }
        writes.add(audit.entry(actor, "ORDER_STATUS", order.id(), detail));
        try {
            table.write(writes);
        } catch (TransactionCanceledException e) {
            throw new ApiException(409, "This order was just changed by someone else. Reload and try again.");
        }
        return find(order.id());
    }

    /** A guest reports a problem. They prove the order is theirs with the phone number it was placed with. */
    public Order raiseIssue(String orderId, IssueReport in) {
        String phone = Validate.phone(in.phone());
        Order order = table.get(KIND, orderId, Order.class);
        if (order == null || !phone.equals(order.customer().phone()))
            throw new ApiException(404, "That mobile number doesn't match this order.");
        return openIssue(order, in).forTracking();
    }

    /** A signed-in customer reports a problem with one of their own orders. */
    public Order raiseIssue(String orderId, IssueReport in, Account account) {
        return openIssue(owned(orderId, account), in).forCustomer();
    }

    private Order openIssue(Order order, IssueReport in) {
        IssueReason reason = Validate.oneOf(IssueReason.class, in.reason(), "reason");
        String at = Ids.now();
        Issue issue = Issue.open(reason, Validate.optionalText(in.note(), "note", 500), at);
        HistoryEntry entry = new HistoryEntry(at, null, "customer", "Problem reported: " + reason);
        try {
            table.write(List.of(table.update(KIND, order.id(),
                    "SET issue = :issue, updatedAt = :now, #history = list_append(#history, :entry)",
                    "attribute_not_exists(issue)", Map.of("#history", "history"),
                    Map.of(":issue", issue, ":now", at, ":entry", List.of(entry)))));
        } catch (TransactionCanceledException e) {
            throw new ApiException(409, "A problem has already been reported for this order. We'll be in touch.");
        }
        return find(order.id());
    }

    public Order resolveIssue(String orderId, IssueResolution in, String actor) {
        Order order = find(orderId);
        if (order.issue() == null || !order.issue().isOpen())
            throw new ApiException(409, "This order has no open problem to resolve.");
        IssueDecision decision = Validate.oneOf(IssueDecision.class, in.decision(), "decision");
        String at = Ids.now();
        Issue resolved = order.issue().resolved(decision, Validate.optionalText(in.note(), "note", 500),
                Validate.optionalText(in.refundRef(), "refundRef", 60), at, actor);
        HistoryEntry entry = new HistoryEntry(at, null, actor, "Problem resolved: " + decision);
        try {
            table.write(List.of(
                    table.update(KIND, order.id(),
                            "SET issue = :issue, updatedAt = :now, #history = list_append(#history, :entry)",
                            "issue.#status = :open", NAMES,
                            Map.of(":issue", resolved, ":now", at, ":entry", List.of(entry), ":open", Issue.OPEN)),
                    audit.entry(actor, "ISSUE_RESOLVED", order.id(), decision.name())));
        } catch (TransactionCanceledException e) {
            throw new ApiException(409, "This problem was just resolved by someone else.");
        }
        return find(order.id());
    }

    private Order find(String orderId) {
        Order order = table.get(KIND, orderId, Order.class);
        if (order == null) throw new ApiException(404, "Order not found.");
        return order;
    }
}
