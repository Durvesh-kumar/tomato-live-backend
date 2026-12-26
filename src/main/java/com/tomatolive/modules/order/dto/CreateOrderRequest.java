package com.tomatolive.modules.order.dto;

import jakarta.validation.constraints.*;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.UUID;

@Builder
public record CreateOrderRequest(

        @NotNull(message = "Restaurant ID is required")
        UUID restaurantId,

        @NotNull(message = "Total amount is required")
        @DecimalMin(value = "0.01", message = "Total amount must be greater than 0")
        @Digits(integer = 8, fraction = 2, message = "Total amount must have up to 8 integer digits and 2 decimal places")
        BigDecimal totalAmount,

        @NotNull(message = "Restaurant latitude is required")
        @DecimalMin(value = "-90.0", message = "Restaurant latitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "Restaurant latitude must be between -90 and 90")
        Double restaurantLat,

        @NotNull(message = "Restaurant longitude is required")
        @DecimalMin(value = "-180.0", message = "Restaurant longitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "Restaurant longitude must be between -180 and 180")
        Double restaurantLng,

        @NotNull(message = "Delivery latitude is required")
        @DecimalMin(value = "-90.0", message = "Delivery latitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "Delivery latitude must be between -90 and 90")
        Double deliveryLat,

        @NotNull(message = "Delivery longitude is required")
        @DecimalMin(value = "-180.0", message = "Delivery longitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "Delivery longitude must be between -180 and 180")
        Double deliveryLng,

        @NotBlank(message = "Delivery address is required")
        @Size(max = 500, message = "Delivery address must not exceed 500 characters")
        String deliveryAddress
) {}