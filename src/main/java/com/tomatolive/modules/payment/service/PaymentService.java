package com.tomatolive.modules.payment.service;

import com.tomatolive.modules.payment.dto.PaymentInitiateRequest;
import com.tomatolive.modules.payment.dto.PaymentResponse;

import java.util.UUID;

/**
 * Service contract for managing payment initiation, retrieval,
 * and gateway webhook processing in TomatoLive.
 */
public interface PaymentService {

    /**
     * Initiates a new payment transaction idempotently using the selected gateway strategy.
     *
     * @param request payment initiation payload containing order ID, amount, provider, and idempotency key
     * @return the initiated (or previously created idempotent) payment response
     */
    PaymentResponse initiatePayment(PaymentInitiateRequest request);

    /**
     * Retrieves the payment record associated with a specific order.
     *
     * @param orderId unique identifier of the order
     * @return the matching payment response
     */
    PaymentResponse getPaymentByOrderId(UUID orderId);

    /**
     * Verifies the HMAC-SHA256 X-Signature header against the raw webhook body
     * and processes the payment event idempotently.
     * Publishes a Kafka event upon valid state transition.
     *
     * @param rawBody         raw JSON webhook payload
     * @param signatureHeader X-Signature header (t=<unix_seconds>,v1=<hex>)
     * @return the updated (or previously processed) payment response
     */
    PaymentResponse handleWebhook(String rawBody, String signatureHeader);
}