package com.tomatolive.modules.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;

import java.util.UUID;

@Builder
public record SupportAskRequest(
        @NotNull(message = "Order ID is required")
        UUID orderId,

        @NotBlank(message = "Question is required")
        String question
) {
}