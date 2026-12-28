package com.tomatolive.modules.order.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.modules.order.dto.CreateOrderRequest;
import com.tomatolive.modules.order.dto.OrderResponse;
import com.tomatolive.modules.order.dto.UpdateOrderStatusRequest;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.service.OrderService;
import com.tomatolive.common.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(
        name = "Orders (M2)",
        description = "Order lifecycle, strict state machine (PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED), "
                + "idempotency, and RBAC. Only ACTIVE users are allowed."
)
public class OrderController {

    private final OrderService orderService;

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            summary = "Create Order [Roles: CUSTOMER | Status: ACTIVE]",
            description = "Creates a new order in PLACED status. Pass Idempotency-Key header to prevent duplicate orders."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Order created (or existing order returned on idempotent replay)"),
            @ApiResponse(responseCode = "400", description = "Invalid request payload"),
            @ApiResponse(responseCode = "403", description = "Forbidden — requires ACTIVE CUSTOMER")
    })
    public ResponseEntity<GlobalApiResponse<OrderResponse>> createOrder(
            @AuthenticationPrincipal UserPrincipal currentUser,
            @Parameter(description = "Unique key to prevent duplicate order creation on retries")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {

        OrderResponse response = orderService.createOrder(currentUser, request, idempotencyKey);
        return ResponseEntity.status(HttpStatus.CREATED).body(
                GlobalApiResponse.success(
                        HttpStatus.CREATED.value(),
                        "Order is created successfully.",
                        response
                )
        );
    }

    @GetMapping("/{orderId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN', 'MANAGER')")
    @Operation(
            summary = "Get Order Details [Roles: OWNER, ADMIN, MANAGER | Status: ACTIVE]",
            description = "Returns full order details including id, status, and total. "
                    + "CUSTOMER/RESTAURANT/RIDER can only view their own linked orders; ADMIN/MANAGER can view any."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Order details returned"),
            @ApiResponse(responseCode = "403", description = "Forbidden — not owner/privileged or user not ACTIVE"),
            @ApiResponse(responseCode = "404", description = "Order not found")
    })
    public ResponseEntity<GlobalApiResponse<OrderResponse>> getOrderById(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Order details retrieved successfully.",
                        orderService.getOrderById(orderId, currentUser)
                )
        );
    }

    @GetMapping("/my-orders")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            summary = "Get My Orders [Roles: CUSTOMER | Status: ACTIVE]",
            description = "Fetches all orders placed by the authenticated customer (cached in Redis)."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Customer orders returned"),
            @ApiResponse(responseCode = "403", description = "Forbidden — requires ACTIVE CUSTOMER")
    })
    public ResponseEntity<GlobalApiResponse<List<OrderResponse>>> getMyOrders(
            @AuthenticationPrincipal UserPrincipal currentUser) {

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Orders details retrieved successfully.",
                        orderService.getMyOrders(currentUser)
                )
        );
    }

    @GetMapping("/rider/my-orders")
    @PreAuthorize("hasRole('RIDER')")
    @Operation(
            summary = "Get Rider Orders [Roles: RIDER | Status: ACTIVE]",
            description = "Fetches all orders assigned to the authenticated rider (cached in Redis)."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Rider orders returned"),
            @ApiResponse(responseCode = "403", description = "Forbidden — requires ACTIVE RIDER")
    })
    public ResponseEntity<GlobalApiResponse<List<OrderResponse>>> getRiderOrders(
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Orders details retrieved successfully.",
                        orderService.getRiderOrders(currentUser)
                )
        );
    }

    @GetMapping("/{orderId}/status")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN', 'MANAGER')")
    @Operation(
            summary = "Get Order Status [Roles: OWNER, ADMIN, MANAGER | Status: ACTIVE]",
            description = "Returns the current live status of an order (short-TTL Redis cache)."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Order status returned"),
            @ApiResponse(responseCode = "403", description = "Forbidden — not owner/privileged or user not ACTIVE"),
            @ApiResponse(responseCode = "404", description = "Order not found")
    })
    public ResponseEntity<GlobalApiResponse<Map<String, Object>>> getOrderStatus(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        OrderStatus status = orderService.getOrderStatus(orderId, currentUser);

        Map<String, Object> response = Map.of(
                "id", orderId,
                "status", status
        );

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Order status retrieved successfully.",
                        response
                )
        );
    }

    @PostMapping("/{orderId}/status")
    @PreAuthorize("hasAnyRole('RESTAURANT', 'RIDER', 'ADMIN', 'MANAGER', 'CUSTOMER')")
    @Operation(
            summary = "Update Order Status [Roles: RESTAURANT, RIDER, CUSTOMER, ADMIN, MANAGER | Status: ACTIVE]",
            description = "Enforces strict state machine: PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED. "
                    + "RESTAURANT: ACCEPTED/READY | RIDER: PICKED_UP/DELIVERED | CUSTOMER: CANCELLED (from PLACED/ACCEPTED) | "
                    + "ADMIN/MANAGER: any legal transition."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Order status updated"),
            @ApiResponse(responseCode = "403", description = "Forbidden — wrong role or user not ACTIVE"),
            @ApiResponse(responseCode = "404", description = "Order not found"),
            @ApiResponse(responseCode = "409", description = "Illegal state machine transition")
    })
    public ResponseEntity<GlobalApiResponse<OrderResponse>> updateOrderStatus(
            @PathVariable UUID orderId,
            @Valid @RequestBody UpdateOrderStatusRequest request,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Order status updated successfully.",
                        orderService.updateOrderStatus(orderId, request.getStatus(), currentUser)
                )
        );
    }

    @DeleteMapping("/{orderId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN', 'MANAGER')")
    @Operation(
            summary = "Cancel Order [Roles: OWNER CUSTOMER, ADMIN, MANAGER | Status: ACTIVE]",
            description = "Cancels an order only if it is in PLACED or ACCEPTED status."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Order cancelled"),
            @ApiResponse(responseCode = "403", description = "Forbidden — not owner/privileged or user not ACTIVE"),
            @ApiResponse(responseCode = "404", description = "Order not found"),
            @ApiResponse(responseCode = "409", description = "Cannot cancel order from current status")
    })
    public ResponseEntity<GlobalApiResponse<OrderResponse>> cancelOrder(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Order cancelled successfully.",
                        orderService.cancelOrder(orderId, currentUser)
                )
        );
    }
}