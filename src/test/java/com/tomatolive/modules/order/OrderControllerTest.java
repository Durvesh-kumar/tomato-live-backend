package com.tomatolive.modules.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import com.tomatolive.modules.order.controller.OrderController;
import com.tomatolive.modules.order.dto.CreateOrderRequest;
import com.tomatolive.modules.order.dto.OrderResponse;
import com.tomatolive.modules.order.dto.UpdateOrderStatusRequest;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.service.OrderService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(OrderController.class)
@AutoConfigureMockMvc(addFilters = false)
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean
    private OrderService orderService;

    @MockitoBean
    private JwtUtils jwtUtils;

    @MockitoBean
    private AuthRepository authRepository;

    @MockitoBean
    private RefreshTokenService refreshTokenService;

    @Test
    @DisplayName("POST /api/orders - Should create order with Idempotency-Key and return 201 Created")
    void createOrder_shouldReturn201() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String idempotencyKey = "idem-order-" + UUID.randomUUID();

        CreateOrderRequest request = CreateOrderRequest.builder()
                .restaurantId(restaurantId)
                .totalAmount(BigDecimal.valueOf(350.00))
                .restaurantLat(28.5355)
                .restaurantLng(77.3910)
                .deliveryLat(28.5455)
                .deliveryLng(77.4010)
                .deliveryAddress("Sector 62, Noida")
                .build();

        OrderResponse response = OrderResponse.builder()
                .id(orderId)
                .restaurantId(restaurantId)
                .totalAmount(BigDecimal.valueOf(350.00))
                .status(OrderStatus.PLACED)
                .build();

        when(orderService.createOrder(any(), eq(request), eq(idempotencyKey)))
                .thenReturn(response);

        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(orderId.toString()))
                .andExpect(jsonPath("$.data.status").value("PLACED"));
    }

    @Test
    @DisplayName("GET /api/orders/{orderId} - Should return order details")
    void getOrderById_shouldReturn200() throws Exception {
        UUID orderId = UUID.randomUUID();

        OrderResponse response = OrderResponse.builder()
                .id(orderId)
                .status(OrderStatus.PLACED)
                .totalAmount(BigDecimal.valueOf(250.00))
                .build();

        when(orderService.getOrderById(eq(orderId), any())).thenReturn(response);

        mockMvc.perform(get("/api/orders/{orderId}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(orderId.toString()))
                .andExpect(jsonPath("$.data.status").value("PLACED"));
    }

    @Test
    @DisplayName("GET /api/orders/my-orders - Should return customer orders list")
    void getMyOrders_shouldReturn200() throws Exception {
        OrderResponse response = OrderResponse.builder()
                .id(UUID.randomUUID())
                .status(OrderStatus.PLACED)
                .build();

        when(orderService.getMyOrders(any())).thenReturn(List.of(response));

        mockMvc.perform(get("/api/orders/my-orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].status").value("PLACED"));
    }

    @Test
    @DisplayName("GET /api/orders/rider/my-orders - Should return rider orders list")
    void getRiderOrders_shouldReturn200() throws Exception {
        OrderResponse response = OrderResponse.builder()
                .id(UUID.randomUUID())
                .status(OrderStatus.PICKED_UP)
                .build();

        when(orderService.getRiderOrders(any())).thenReturn(List.of(response));

        mockMvc.perform(get("/api/orders/rider/my-orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].status").value("PICKED_UP"));
    }

    @Test
    @DisplayName("GET /api/orders/{orderId}/status - Should return live order status")
    void getOrderStatus_shouldReturn200() throws Exception {
        UUID orderId = UUID.randomUUID();

        when(orderService.getOrderStatus(eq(orderId), any())).thenReturn(OrderStatus.READY);

        mockMvc.perform(get("/api/orders/{orderId}/status", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(orderId.toString()))
                .andExpect(jsonPath("$.data.status").value("READY"));
    }

    @Test
    @DisplayName("POST /api/orders/{orderId}/status - Should update order status to READY")
    void updateOrderStatus_shouldReturn200() throws Exception {
        UUID orderId = UUID.randomUUID();

        UpdateOrderStatusRequest request = UpdateOrderStatusRequest.builder()
                .status(OrderStatus.READY)
                .build();

        OrderResponse response = OrderResponse.builder()
                .id(orderId)
                .status(OrderStatus.READY)
                .build();

        when(orderService.updateOrderStatus(eq(orderId), eq(OrderStatus.READY), any()))
                .thenReturn(response);

        mockMvc.perform(post("/api/orders/{orderId}/status", orderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("READY"));
    }

    @Test
    @DisplayName("DELETE /api/orders/{orderId} - Should cancel order successfully")
    void cancelOrder_shouldReturn200() throws Exception {
        UUID orderId = UUID.randomUUID();

        OrderResponse response = OrderResponse.builder()
                .id(orderId)
                .status(OrderStatus.CANCELLED)
                .build();

        when(orderService.cancelOrder(eq(orderId), any())).thenReturn(response);

        mockMvc.perform(delete("/api/orders/{orderId}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
    }
}