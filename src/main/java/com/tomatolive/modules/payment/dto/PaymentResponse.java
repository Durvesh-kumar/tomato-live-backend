package com.tomatolive.modules.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.modules.payment.enums.PaymentProvider;
import com.tomatolive.modules.payment.enums.PaymentStatus;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentResponse {

    private UUID id;

    @JsonProperty("order_id")
    private UUID orderId;

    private BigDecimal amount;
    private String currency;
    private PaymentStatus status;
    private PaymentProvider provider;

    @JsonProperty("idempotency_key")
    private String idempotencyKey;

    @JsonProperty("provider_transaction_id")
    private String providerTransactionId;

    @JsonProperty("failure_reason")
    private String failureReason;

    @JsonProperty("created_at")
    private Instant createdAt;

    @JsonProperty("updated_at")
    private Instant updatedAt;
}