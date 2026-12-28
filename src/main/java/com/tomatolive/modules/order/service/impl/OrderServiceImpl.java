package com.tomatolive.modules.order.service.impl;

import com.tomatolive.common.config.RedisCacheConfig;
import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.common.security.UserPrincipal;
import com.tomatolive.common.util.ValidateUserStatus;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.dispatch.kafka.DispatchEventProducer;
import com.tomatolive.modules.dispatch.kafka.OrderReadyEvent;
import com.tomatolive.modules.order.dto.CreateOrderRequest;
import com.tomatolive.modules.order.dto.OrderResponse;
import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.order.service.OrderService;
import com.tomatolive.modules.payment.enums.PaymentStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private static final String RIDER_CAPACITY_PREFIX = "tomato:live:rider:active_orders:";

    private final OrderRepository orderRepository;
    private final ValidateUserStatus validateUserStatus;
    private final DispatchEventProducer dispatchEventProducer;
    private final PaymentRepository paymentRepository;
    private final CacheManager cacheManager;
    private final StringRedisTemplate stringRedisTemplate;

    private void ensureActiveUser(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new ForbiddenException(
                    "ACCESS_DENIED",
                    "Authentication required");
        }
        UserStatus status = currentUser.getStatus();
        validateUserStatus.validateUserStatusPurpose(status, OtpPurpose.LOGIN);
    }

    private Role getUserRole(UserPrincipal user) {
        if (user == null || user.getRole() == null) {
            throw new ForbiddenException("ACCESS_DENIED", "User role is missing");
        }
        return user.getRole();
    }

    private boolean isPrivileged(UserPrincipal user) {
        Role role = getUserRole(user);
        return role == Role.ADMIN || role == Role.MANAGER;
    }

    private void ensureCanViewOrder(Order order, UserPrincipal currentUser) {
        if (isPrivileged(currentUser)) {
            return;
        }
        UUID userId = currentUser.getId();
        boolean isOwner = userId.equals(order.getCustomerId())
                || userId.equals(order.getRestaurantId())
                || (order.getRiderId() != null && userId.equals(order.getRiderId()));

        if (!isOwner) {
            throw new ForbiddenException(
                    "ACCESS_DENIED",
                    "You do not have permission to access this order"
            );
        }
    }

    private void evictOrderCaches(Order order) {
        Cache ordersCache = cacheManager.getCache(RedisCacheConfig.CACHE_ORDERS);
        if (ordersCache != null) ordersCache.evict(order.getId());

        Cache statusCache = cacheManager.getCache(RedisCacheConfig.CACHE_ORDER_STATUS);
        if (statusCache != null) statusCache.evict(order.getId());

        if (order.getCustomerId() != null) {
            Cache customerCache = cacheManager.getCache(RedisCacheConfig.CACHE_CUSTOMER_ORDERS);
            if (customerCache != null) customerCache.evict(order.getCustomerId());
        }
        if (order.getRiderId() != null) {
            Cache riderCache = cacheManager.getCache(RedisCacheConfig.CACHE_RIDER_ORDERS);
            if (riderCache != null) riderCache.evict(order.getRiderId());
        }
    }

    private void releaseRiderCapacityIfNeeded(Order order, OrderStatus previousStatus, OrderStatus nextStatus) {
        if (order.getRiderId() == null) {
            return;
        }
        boolean wasActive = previousStatus == OrderStatus.READY || previousStatus == OrderStatus.PICKED_UP;
        boolean nowTerminal = nextStatus == OrderStatus.DELIVERED || nextStatus == OrderStatus.CANCELLED;
        if (wasActive && nowTerminal) {
            String key = RIDER_CAPACITY_PREFIX + order.getRiderId();
            Long val = stringRedisTemplate.opsForValue().decrement(key);
            if (val != null && val < 0) {
                stringRedisTemplate.opsForValue().set(key, "0");
            }
        }
    }

    @Override
    @Transactional
    @CacheEvict(value = RedisCacheConfig.CACHE_CUSTOMER_ORDERS, key = "#currentUser.id")
    public OrderResponse createOrder(UserPrincipal currentUser, CreateOrderRequest request, String idempotencyKey) {
        ensureActiveUser(currentUser);

        String cleanKey = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey.trim()
                : null;

        if (cleanKey != null) {
            Optional<Order> existing = orderRepository.findByIdempotencyKey(cleanKey);
            if (existing.isPresent()) {
                log.info("Idempotent replay detected for key={} -> orderId={}",
                        cleanKey, existing.get().getId());
                return OrderResponse.from(existing.get());
            }
        }

        Order order = Order.builder()
                .customerId(currentUser.getId())
                .restaurantId(request.restaurantId())
                .totalAmount(request.totalAmount())
                .restaurantLat(request.restaurantLat())
                .restaurantLng(request.restaurantLng())
                .deliveryAddress(request.deliveryAddress())
                .deliveryLat(request.deliveryLat())
                .deliveryLng(request.deliveryLng())
                .status(OrderStatus.PLACED)
                .idempotencyKey(cleanKey)
                .build();

        try {
            Order saved = orderRepository.saveAndFlush(order);
            return OrderResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            if (cleanKey != null) {
                return orderRepository.findByIdempotencyKey(cleanKey)
                        .map(OrderResponse::from)
                        .orElseThrow(() -> ex);
            }
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
//    @Cacheable(value = RedisCacheConfig.CACHE_ORDERS, key = "#orderId", unless = "#result == null")
    public OrderResponse getOrderById(UUID orderId, UserPrincipal currentUser) {
        ensureActiveUser(currentUser);
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        ensureCanViewOrder(order, currentUser);
        return OrderResponse.from(order);
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(
            value = RedisCacheConfig.CACHE_CUSTOMER_ORDERS,
            key = "#currentUser.id",
            unless = "#result == null || #result.isEmpty()"
    )
    public List<OrderResponse> getMyOrders(UserPrincipal currentUser) {
        ensureActiveUser(currentUser);
        return orderRepository.findByCustomerIdOrderByCreatedAtDesc(currentUser.getId()).stream()
                .map(OrderResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(
            value = RedisCacheConfig.CACHE_RIDER_ORDERS,
            key = "#currentUser.id",
            unless = "#result == null || #result.isEmpty()"
    )
    public List<OrderResponse> getRiderOrders(UserPrincipal currentUser) {
        ensureActiveUser(currentUser);
        return orderRepository.findByRiderIdOrderByCreatedAtDesc(currentUser.getId()).stream()
                .map(OrderResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
//    @Cacheable(value = RedisCacheConfig.CACHE_ORDER_STATUS, key = "#orderId", unless = "#result == null")
    public OrderStatus getOrderStatus(UUID orderId, UserPrincipal currentUser) {
        ensureActiveUser(currentUser);
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        ensureCanViewOrder(order, currentUser);
        return order.getStatus();
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = RedisCacheConfig.CACHE_ORDERS, key = "#orderId"),
            @CacheEvict(value = RedisCacheConfig.CACHE_ORDER_STATUS, key = "#orderId"),
            @CacheEvict(value = RedisCacheConfig.CACHE_CUSTOMER_ORDERS, key = "#result.customerId", condition = "#result != null && #result.customerId != null"),
            @CacheEvict(value = RedisCacheConfig.CACHE_RIDER_ORDERS, key = "#result.riderId", condition = "#result != null && #result.riderId != null")
    })
    public OrderResponse updateOrderStatus(UUID orderId, OrderStatus nextStatus, UserPrincipal currentUser) {
        ensureActiveUser(currentUser);

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        OrderStatus current = order.getStatus();
        if (current == nextStatus) {
            return OrderResponse.from(order);
        }

        Role role = currentUser.getRole();
        if (role != Role.ADMIN && role != Role.MANAGER) {
            switch (nextStatus) {
                case ACCEPTED, READY -> {
                    if (role != Role.RESTAURANT || !currentUser.getId().equals(order.getRestaurantId())) {
                        throw new ForbiddenException(
                                "ACCESS_DENIED",
                                "Only the assigned RESTAURANT, ADMIN, or MANAGER can mark order as " + nextStatus
                        );
                    }
                }
                case PICKED_UP, DELIVERED -> {
                    if (role != Role.RIDER || !currentUser.getId().equals(order.getRiderId())) {
                        throw new ForbiddenException(
                                "ACCESS_DENIED",
                                "Only the assigned RIDER, ADMIN, or MANAGER can mark order as " + nextStatus
                        );
                    }
                }
                case CANCELLED -> {
                    if (role != Role.CUSTOMER || !currentUser.getId().equals(order.getCustomerId())) {
                        throw new ForbiddenException(
                                "ACCESS_DENIED",
                                "Only the order owner CUSTOMER, ADMIN, or MANAGER can cancel this order"
                        );
                    }
                }
                default -> throw new AccessDeniedException(
                        "Role " + role + " is not allowed to transition order to " + nextStatus
                );
            }
        }

        if (!current.canTransitionTo(nextStatus)) {
            throw new ConflictException(
                    "INVALID_TRANSITION",
                    "Illegal order state transition from " + current + " to " + nextStatus
            );
        }

        if (nextStatus == OrderStatus.ACCEPTED) {
            boolean paymentSucceeded = paymentRepository.findByOrderId(orderId)
                    .map(p -> p.getStatus() == PaymentStatus.SUCCESS)
                    .orElse(false);

            if (!paymentSucceeded) {
                throw new ConflictException(
                        "PAYMENT_REQUIRED",
                        "Order cannot be accepted until payment succeeds."
                );
            }
        }

        order.setStatus(nextStatus);
        Order saved = orderRepository.save(order);
        releaseRiderCapacityIfNeeded(saved, current, nextStatus);

        if (nextStatus == OrderStatus.READY) {
            dispatchEventProducer.publishOrderReady(new OrderReadyEvent(
                    saved.getId(),
                    saved.getRestaurantLat(),
                    saved.getRestaurantLng(),
                    Instant.now()
            ));
            log.info("Order {} marked READY — OrderReadyEvent published to Kafka", saved.getId());
        }

        return OrderResponse.from(saved);
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = RedisCacheConfig.CACHE_ORDERS, key = "#orderId"),
            @CacheEvict(value = RedisCacheConfig.CACHE_ORDER_STATUS, key = "#orderId"),
            @CacheEvict(value = RedisCacheConfig.CACHE_CUSTOMER_ORDERS, key = "#result.customerId", condition = "#result != null && #result.customerId != null")
    })
    public OrderResponse cancelOrder(UUID orderId, UserPrincipal currentUser) {
        ensureActiveUser(currentUser);

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        if (!isPrivileged(currentUser) && !order.getCustomerId().equals(currentUser.getId())) {
            throw new ForbiddenException(
                    "ACCESS_DENIED",
                    "Only the order owner, ADMIN, or MANAGER can cancel this order"
            );
        }

        OrderStatus previous = order.getStatus();
        if (!previous.canTransitionTo(OrderStatus.CANCELLED)) {
            throw new ConflictException(
                    "INVALID_TRANSITION",
                    "Order cannot be cancelled from status: " + previous
            );
        }

        order.setStatus(OrderStatus.CANCELLED);
        Order saved = orderRepository.save(order);
        releaseRiderCapacityIfNeeded(saved, previous, OrderStatus.CANCELLED);
        return OrderResponse.from(saved);
    }

    @Override
    @Transactional
    public void markPaymentSucceeded(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        if (order.getStatus() == OrderStatus.PLACED && order.getStatus().canTransitionTo(OrderStatus.ACCEPTED)) {
            order.setStatus(OrderStatus.ACCEPTED);
            Order saved = orderRepository.save(order);
            evictOrderCaches(saved);
            log.info("Order {} automatically transitioned PLACED -> ACCEPTED after payment SUCCESS", orderId);
        } else {
            log.info("Skipping PLACED -> ACCEPTED for order {} because current status is {}",
                    orderId, order.getStatus());
        }
    }

    @Override
    @Transactional
    public void markPaymentFailed(UUID orderId, String reason) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        log.warn("Payment FAILED for orderId={} (status={}): {}", orderId, order.getStatus(), reason);
        evictOrderCaches(order);
    }

    @Override
    @Transactional
    public void markPaymentRefunded(UUID orderId, String reason) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        log.info("Payment REFUNDED for orderId={} (status={}): {}", orderId, order.getStatus(), reason);
        evictOrderCaches(order);
    }
}