package com.tomatolive.modules.payment.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.modules.payment.enums.PaymentStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentWebhookRequest {

    @NotBlank(message = "Provider transaction ID is required")
    @JsonProperty("provider_transaction_id")
    private String providerTransactionId;

    @NotNull(message = "Payment status is required")
    private PaymentStatus status;

    @JsonProperty("failure_reason")
    private String failureReason;

    @NotBlank(message = "Signature is required")
    private String signature;
}