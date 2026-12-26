package com.tomatolive.modules.order.dto;


import com.tomatolive.modules.order.enums.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Request payload to transition an order to a new status")
public class UpdateOrderStatusRequest {

    @NotNull(message = "Order status is required")
    @Schema(
            description = "Target order status. Allowed flow: PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED (or CANCELLED from PLACED/ACCEPTED)",
            example = "READY",
            requiredMode = Schema.RequiredMode.REQUIRED
    )
    private OrderStatus status;
}