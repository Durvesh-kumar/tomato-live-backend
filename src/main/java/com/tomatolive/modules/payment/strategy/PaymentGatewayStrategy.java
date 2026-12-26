package com.tomatolive.modules.payment.strategy;

import com.tomatolive.modules.payment.entity.Payment;
import com.tomatolive.modules.payment.enums.PaymentProvider;

public interface PaymentGatewayStrategy {

    PaymentProvider getProvider();

    String initiatePayment(Payment payment);

    boolean verifyWebhookSignature(String payload, String signature);
}