package com.tomatolive.modules.order;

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
import com.tomatolive.modules.order.service.impl.OrderServiceImpl;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private ValidateUserStatus validateUserStatus;

    @Mock
    private DispatchEventProducer dispatchEventProducer;

    @Mock
    private PaymentRepository paymentRepository;

    // Added missing mocks required by OrderServiceImpl
    @Mock
    private CacheManager cacheManager;

    @Mock
    private Cache cache;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @InjectMocks
    private OrderServiceImpl orderService;

    private UUID customerId;
    private UUID restaurantId;
    private UUID riderId;
    private UserPrincipal customer;
    private UserPrincipal restaurant;
    private UserPrincipal rider;
    private UserPrincipal admin;

    @BeforeEach
    void setUp() {
        customerId = UUID.randomUUID();
        restaurantId = UUID.randomUUID();
        riderId = UUID.randomUUID();

        customer = UserPrincipal.builder()
                .id(customerId)
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .build();

        restaurant = UserPrincipal.builder()
                .id(restaurantId)
                .role(Role.RESTAURANT)
                .status(UserStatus.ACTIVE)
                .build();

        rider = UserPrincipal.builder()
                .id(riderId)
                .role(Role.RIDER)
                .status(UserStatus.ACTIVE)
                .build();

        admin = UserPrincipal.builder()
                .id(UUID.randomUUID())
                .role(Role.ADMIN)
                .status(UserStatus.ACTIVE)
                .build();

        lenient().doNothing().when(validateUserStatus)
                .validateUserStatusPurpose(UserStatus.ACTIVE, OtpPurpose.LOGIN);

        // Stub Redis and CacheManager safely to prevent NullPointerException in releaseRiderCapacityIfNeeded
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(valueOperations.decrement(anyString())).thenReturn(0L);
        lenient().when(cacheManager.getCache(anyString())).thenReturn(cache);
    }

    private CreateOrderRequest buildCreateRequest() {
        return CreateOrderRequest.builder()
                .restaurantId(restaurantId)
                .totalAmount(BigDecimal.valueOf(350.00))
                .restaurantLat(28.5355)
                .restaurantLng(77.3910)
                .deliveryLat(28.5455)
                .deliveryLng(77.4010)
                .deliveryAddress("Sector 62, Noida")
                .build();
    }

    private Order buildOrder(UUID orderId, OrderStatus status) {
        return Order.builder()
                .id(orderId)
                .customerId(customerId)
                .restaurantId(restaurantId)
                .riderId(riderId)
                .status(status)
                .totalAmount(BigDecimal.valueOf(350.00))
                .restaurantLat(28.5355)
                .restaurantLng(77.3910)
                .deliveryLat(28.5455)
                .deliveryLng(77.4010)
                .deliveryAddress("Sector 62, Noida")
                .build();
    }

    // -------------------------------------------------------
    // 1. Create Order & Idempotency Tests
    // -------------------------------------------------------

    @Test
    @DisplayName("createOrder - Should create a new PLACED order when idempotency key is fresh")
    void createOrder_newKey_shouldSaveAndReturnPlacedOrder() {
        CreateOrderRequest req = buildCreateRequest();
        UUID orderId = UUID.randomUUID();

        when(orderRepository.findByIdempotencyKey("idem-order-1")).thenReturn(Optional.empty());
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(orderId);
            return o;
        });

        OrderResponse res = orderService.createOrder(customer, req, "idem-order-1");

        assertThat(res.getId()).isEqualTo(orderId);
        assertThat(res.getStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(res.getTotalAmount()).isEqualByComparingTo("350.00");
        verify(orderRepository).saveAndFlush(any(Order.class));
    }

    @Test
    @DisplayName("createOrder - Should return existing order on duplicate Idempotency-Key without saving again")
    void createOrder_duplicateKey_shouldReturnExistingOrder() {
        CreateOrderRequest req = buildCreateRequest();
        Order existing = buildOrder(UUID.randomUUID(), OrderStatus.PLACED);

        when(orderRepository.findByIdempotencyKey("idem-dup-1")).thenReturn(Optional.of(existing));

        OrderResponse res = orderService.createOrder(customer, req, "idem-dup-1");

        assertThat(res.getId()).isEqualTo(existing.getId());
        verify(orderRepository, never()).saveAndFlush(any());
    }

    // -------------------------------------------------------
    // 2. State Machine & Kafka Dispatch Tests
    // -------------------------------------------------------

    @Test
    @DisplayName("updateOrderStatus - Marking order READY should save AND publish OrderReadyEvent to Kafka")
    void updateOrderStatus_toReady_shouldPublishKafkaDispatchEvent() {
        UUID orderId = UUID.randomUUID();
        Order acceptedOrder = buildOrder(orderId, OrderStatus.ACCEPTED);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(acceptedOrder));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse res = orderService.updateOrderStatus(orderId, OrderStatus.READY, restaurant);

        assertThat(res.getStatus()).isEqualTo(OrderStatus.READY);

        ArgumentCaptor<OrderReadyEvent> eventCaptor = ArgumentCaptor.forClass(OrderReadyEvent.class);
        verify(dispatchEventProducer, times(1)).publishOrderReady(eventCaptor.capture());

        OrderReadyEvent published = eventCaptor.getValue();
        assertThat(published.orderId()).isEqualTo(orderId);
        assertThat(published.restaurantLat()).isEqualTo(28.5355);
        assertThat(published.restaurantLng()).isEqualTo(77.3910);
    }

    @Test
    @DisplayName("updateOrderStatus - Marking order ACCEPTED without successful payment throws ConflictException and does not publish Kafka event")
    void updateOrderStatus_toAccepted_shouldNotPublishKafkaEvent() {
        UUID orderId = UUID.randomUUID();
        Order placedOrder = buildOrder(orderId, OrderStatus.PLACED);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(placedOrder));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

        assertThrows(ConflictException.class, () ->
                orderService.updateOrderStatus(orderId, OrderStatus.ACCEPTED, restaurant)
        );

        verify(orderRepository, never()).save(any(Order.class));
        verifyNoInteractions(dispatchEventProducer);
    }

    @Test
    @DisplayName("updateOrderStatus - Illegal transition (PLACED -> DELIVERED) should throw ConflictException (409)")
    void updateOrderStatus_illegalTransition_shouldThrowConflict() {
        UUID orderId = UUID.randomUUID();
        Order placedOrder = buildOrder(orderId, OrderStatus.PLACED);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(placedOrder));

        assertThatThrownBy(() -> orderService.updateOrderStatus(orderId, OrderStatus.DELIVERED, admin))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Illegal order state transition");

        verify(orderRepository, never()).save(any());
        verifyNoInteractions(dispatchEventProducer);
    }

    @Test
    @DisplayName("updateOrderStatus - Rider assigned to order can mark READY -> PICKED_UP -> DELIVERED")
    void updateOrderStatus_riderCanPickUpAndDeliver() {
        UUID orderId = UUID.randomUUID();
        Order readyOrder = buildOrder(orderId, OrderStatus.READY);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(readyOrder));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse pickedUp = orderService.updateOrderStatus(orderId, OrderStatus.PICKED_UP, rider);
        assertThat(pickedUp.getStatus()).isEqualTo(OrderStatus.PICKED_UP);

        OrderResponse delivered = orderService.updateOrderStatus(orderId, OrderStatus.DELIVERED, rider);
        assertThat(delivered.getStatus()).isEqualTo(OrderStatus.DELIVERED);
        verify(valueOperations).decrement("tomato:live:rider:active_orders:" + riderId);
    }

    @Test
    @DisplayName("updateOrderStatus - Customer cannot mark order as READY (RBAC ForbiddenException)")
    void updateOrderStatus_customerCannotMarkReady_shouldThrowForbidden() {
        UUID orderId = UUID.randomUUID();
        Order acceptedOrder = buildOrder(orderId, OrderStatus.ACCEPTED);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(acceptedOrder));

        assertThatThrownBy(() -> orderService.updateOrderStatus(orderId, OrderStatus.READY, customer))
                .isInstanceOf(ForbiddenException.class);
    }

    // -------------------------------------------------------
    // 3. Get & Cancel Order Tests
    // -------------------------------------------------------

    @Test
    @DisplayName("getOrderById - Owner can view order, unrelated user gets ForbiddenException")
    void getOrderById_rbacCheck() {
        UUID orderId = UUID.randomUUID();
        Order order = buildOrder(orderId, OrderStatus.PLACED);
        UserPrincipal stranger = UserPrincipal.builder()
                .id(UUID.randomUUID())
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        OrderResponse ownerView = orderService.getOrderById(orderId, customer);
        assertThat(ownerView.getId()).isEqualTo(orderId);

        assertThatThrownBy(() -> orderService.getOrderById(orderId, stranger))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @DisplayName("getOrderById - Missing order throws ResourceNotFoundException (404)")
    void getOrderById_notFound_shouldThrow404() {
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.getOrderById(orderId, customer))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("cancelOrder - Customer can cancel PLACED order, cannot cancel READY order")
    void cancelOrder_stateRules() {
        UUID orderId1 = UUID.randomUUID();
        UUID orderId2 = UUID.randomUUID();
        Order placedOrder = buildOrder(orderId1, OrderStatus.PLACED);
        Order readyOrder = buildOrder(orderId2, OrderStatus.READY);

        when(orderRepository.findById(orderId1)).thenReturn(Optional.of(placedOrder));
        when(orderRepository.findById(orderId2)).thenReturn(Optional.of(readyOrder));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse cancelled = orderService.cancelOrder(orderId1, customer);
        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);

        assertThatThrownBy(() -> orderService.cancelOrder(orderId2, customer))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("cannot be cancelled");
    }

    @Test
    @DisplayName("getMyOrders - Should return customer's orders list")
    void getMyOrders_shouldReturnOrdersList() {
        Order order = buildOrder(UUID.randomUUID(), OrderStatus.PLACED);
        when(orderRepository.findByCustomerIdOrderByCreatedAtDesc(customerId)).thenReturn(List.of(order));

        List<OrderResponse> list = orderService.getMyOrders(customer);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).getCustomerId()).isEqualTo(customerId);
    }
}