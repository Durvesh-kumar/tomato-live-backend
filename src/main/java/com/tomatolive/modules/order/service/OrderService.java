package com.tomatolive.modules.order.service;

import com.tomatolive.modules.order.dto.CreateOrderRequest;
import com.tomatolive.modules.order.dto.OrderResponse;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.common.security.UserPrincipal;

import java.util.List;
import java.util.UUID;

/**
 * Contract for Order module (M2) covering idempotent creation,
 * strict state-machine transitions, RBAC, and order queries.
 */
public interface OrderService {

    /**
     * Creates a new order in PLACED status with optional Idempotency-Key support.
     * Replaying the same key returns the existing order instead of creating a duplicate.
     */
    OrderResponse createOrder(UserPrincipal currentUser, CreateOrderRequest request, String idempotencyKey);

    /**
     * Returns full order details (including id, status, and total).
     * Accessible to the linked owner (CUSTOMER/RESTAURANT/RIDER), ADMIN, or MANAGER.
     */
    OrderResponse getOrderById(UUID orderId, UserPrincipal currentUser);

    /**
     * Lists all orders placed by the authenticated customer.
     */
    List<OrderResponse> getMyOrders(UserPrincipal currentUser);

    /**
     * Lists all orders assigned to the authenticated rider.
     */
    List<OrderResponse> getRiderOrders(UserPrincipal currentUser);

    /**
     * Returns the current status of an order.
     */
    OrderStatus getOrderStatus(UUID orderId, UserPrincipal currentUser);

    /**
     * Transitions an order status while enforcing the strict state machine
     * (PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED) and single-role RBAC.
     */
    OrderResponse updateOrderStatus(UUID orderId, OrderStatus nextStatus, UserPrincipal currentUser);

    /**
     * Cancels an order if it is in PLACED or ACCEPTED status.
     */
    OrderResponse cancelOrder(UUID orderId, UserPrincipal currentUser);

    void markPaymentSucceeded(UUID orderId);
    void markPaymentFailed(UUID orderId, String reason);
    void markPaymentRefunded(UUID orderId, String reason);
}