package com.tomatolive.modules.payment.strategy;

import com.tomatolive.modules.payment.entity.Payment;
import com.tomatolive.modules.payment.enums.PaymentProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class MockPaymentGatewayStrategy implements PaymentGatewayStrategy {

    @Value("${payment.mock.webhook-secret:mock-secret-key}")
    private String webhookSecret;

    @Override
    public PaymentProvider getProvider() {
        return PaymentProvider.MOCK_GATEWAY;
    }

    @Override
    public String initiatePayment(Payment payment) {
        return "MOCK_TXN_" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
    }

    @Override
    public boolean verifyWebhookSignature(String payload, String signature) {
        return webhookSecret.equals(signature);
    }
}