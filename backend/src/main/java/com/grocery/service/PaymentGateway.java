package com.grocery.service;

import com.grocery.domain.Order;

/**
 * PLACEHOLDER: online payment (UPI, cards, net banking) is not built yet. The shop takes cash on
 * delivery only, and nothing implements or calls this interface.
 *
 * To add a payment gateway such as Razorpay, Cashfree or PhonePe:
 *
 *   1. Open a merchant account with the gateway and finish its KYC. Put the API key and secret in
 *      AWS Secrets Manager (never in code or in the repository) and let the function read them.
 *   2. Implement this interface for the gateway, using its hosted checkout so that card and UPI
 *      details never touch this application.
 *   3. In CheckoutService.placeOrder, accept paymentMethod "ONLINE": save the order with status
 *      PAYMENT_PENDING (stock is taken exactly as it is today), call start(order), and return
 *      what the browser needs to open the gateway's checkout.
 *   4. Add POST /api/payments/webhook in ApiRoutes. Check isGenuine(...) first, ignore events
 *      already seen (store each event ID, as CheckoutService does for idempotency keys), then
 *      mark the order PAID and move it to PLACED.
 *   5. Add a scheduled function that cancels orders still PAYMENT_PENDING after 15 minutes. The
 *      existing cancel path puts their stock back.
 *   6. In the storefront (CartView.vue), enable the "UPI or card" option that is shown disabled.
 *   7. Refunds: call the gateway's refund API from OrderService.resolveIssue when the decision is
 *      REFUND, and record the gateway's refund ID as refundRef.
 *
 * Amounts are in paise throughout, which is also what Indian gateways expect.
 */
public interface PaymentGateway {

    /** What the browser needs to open the gateway's checkout for one order. */
    record PaymentRequest(String gatewayOrderId, long amountInPaise, String currency) {}

    /** Registers the order with the gateway so the customer can pay for it. */
    PaymentRequest start(Order order);

    /** Whether a webhook call really came from the gateway (its signature matches the payload). */
    boolean isGenuine(String payload, String signature);
}
