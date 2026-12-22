package com.grocery.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.grocery.domain.Account;
import com.grocery.domain.Cart;
import com.grocery.domain.Customer;
import com.grocery.domain.HistoryEntry;
import com.grocery.domain.Ids;
import com.grocery.domain.Inputs.PlaceOrder;
import com.grocery.domain.Inputs.QuoteRequest;
import com.grocery.domain.Order;
import com.grocery.domain.OrderLine;
import com.grocery.domain.OrderStatus;
import com.grocery.domain.Problem;
import com.grocery.domain.Quote;
import com.grocery.domain.Validate;
import com.grocery.error.ApiException;
import com.grocery.store.Table;

import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** Quotes a cart and turns it into an order. */
public class CheckoutService {
    private static final String IDEMPOTENCY_KIND = "IDEMP";
    private static final String CONDITION_FAILED = "ConditionalCheckFailed";

    /** Remembers which order an idempotency key produced. DynamoDB deletes it after ttl (epoch seconds). */
    record IdempotencyRecord(String orderId, long ttl) {}

    /** The outcome of placing an order: the order, and whether this request is the one that created it. */
    public record Placed(Order order, boolean created) {}

    private final Table table;
    private final CatalogService catalog;
    private final DeliveryService delivery;

    public CheckoutService(Table table, CatalogService catalog, DeliveryService delivery) {
        this.table = table;
        this.catalog = catalog;
        this.delivery = delivery;
    }

    public Quote quote(QuoteRequest in) {
        return Pricing.quote(Cart.of(in.items()), catalog.byId(), delivery.check(in.pin()));
    }

    /**
     * Places a cash-on-delivery order. Stock is taken and the order saved in one all-or-nothing
     * write, so two customers can never buy the same last item. Sending the same idempotencyKey
     * again (a double tap, a retry on a bad connection) returns the first order instead of a new one.
     *
     * @param account the signed-in customer placing the order, or null for a guest. An account's
     *                orders are listed under "My orders"; a guest's can only be found by order ID.
     */
    public Placed placeOrder(PlaceOrder in, Account account) {
        String key = Validate.idempotencyKey(in.idempotencyKey());
        Order earlier = orderFor(key);
        if (earlier != null) return new Placed(earlier, false);

        // TODO(payments): accept "ONLINE" here once a payment gateway is connected. The steps are
        // in PaymentGateway.java and in the README's to-do list.
        if (!Order.CASH_ON_DELIVERY.equals(in.paymentMethod()))
            throw new ApiException(400, "Only cash on delivery is available right now.");
        if (in.customer() == null) throw new ApiException(400, "Delivery details are required.");
        Customer customer = new Customer(
                Validate.text(in.customer().name(), "name", 2, 60),
                Validate.phone(in.customer().phone()),
                Validate.text(in.customer().address(), "address", 10, 300),
                Validate.pin(in.customer().pin()));

        Quote quote = quote(new QuoteRequest(customer.pin(), in.items()));
        if (!quote.serviceable())
            throw new ApiException(422, "Sorry, we don't deliver to PIN code " + customer.pin() + " yet.");
        if (!quote.problems().isEmpty())
            throw new ApiException(409, "Some items in your cart are no longer available.", Map.of("problems", quote.problems()));

        Instant now = Instant.now();
        String at = Ids.timestamp(now);
        Order order = new Order(Ids.newOrderId(now.getEpochSecond()), OrderStatus.PLACED, Order.CASH_ON_DELIVERY,
                Order.PAYMENT_PENDING, customer, quote.items(), quote.subtotal(), quote.deliveryFee(), quote.total(),
                quote.eta(), null, null, at, at, List.of(new HistoryEntry(at, OrderStatus.PLACED, "customer", null)), null,
                account == null ? null : account.id(), account == null ? null : account.email());

        List<TransactWriteItem> writes = new ArrayList<>();
        for (OrderLine line : order.items()) writes.add(catalog.takeStock(line.productId(), line.qty(), at));
        writes.add(table.put(OrderService.KIND, order.id(), order, "attribute_not_exists(pk)", null));
        writes.add(table.put(IDEMPOTENCY_KIND, key,
                new IdempotencyRecord(order.id(), now.plus(2, ChronoUnit.DAYS).getEpochSecond()),
                "attribute_not_exists(pk)", null));
        try {
            table.write(writes);
        } catch (TransactionCanceledException e) {
            List<CancellationReason> reasons = e.cancellationReasons();
            boolean keyAlreadyUsed = reasons.size() == writes.size()
                    && CONDITION_FAILED.equals(reasons.get(reasons.size() - 1).code());
            // The same request, sent twice at the same moment: the other copy won, so return its order.
            Order first = keyAlreadyUsed ? orderFor(key) : null;
            if (first != null) return new Placed(first, false);
            throw refusal(reasons, order.items());
        }
        return new Placed(order.forCustomer(), true);
    }

    /** Explains why the order could not be saved. Reasons arrive in the same order as the writes. */
    private static ApiException refusal(List<CancellationReason> reasons, List<OrderLine> lines) {
        List<Problem> soldOut = new ArrayList<>();
        for (int i = 0; i < lines.size() && i < reasons.size(); i++) {
            if (CONDITION_FAILED.equals(reasons.get(i).code()))
                soldOut.add(Problem.unavailable(lines.get(i).productId(), lines.get(i).title()));
        }
        if (!soldOut.isEmpty())
            return new ApiException(409, "Some items just sold out. Please review your cart.", Map.of("problems", soldOut));
        return new ApiException(503, "We're busy right now. Please try again in a moment.");
    }

    private Order orderFor(String key) {
        IdempotencyRecord record = table.get(IDEMPOTENCY_KIND, key, IdempotencyRecord.class);
        if (record == null) return null;
        Order order = table.get(OrderService.KIND, record.orderId(), Order.class);
        return order == null ? null : order.forCustomer();
    }
}
