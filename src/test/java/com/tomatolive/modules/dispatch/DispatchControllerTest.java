package com.tomatolive.modules.dispatch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import com.tomatolive.modules.dispatch.controller.DispatchController;
import com.tomatolive.modules.dispatch.dto.AcceptOfferResponse;
import com.tomatolive.modules.dispatch.dto.RiderLocationUpdateRequest;
import com.tomatolive.modules.dispatch.dto.RiderOfferItem;
import com.tomatolive.modules.dispatch.dto.RiderOffersResponse;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;
import com.tomatolive.modules.location.service.LocationService;
import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DispatchController.class)
@AutoConfigureMockMvc(addFilters = false)
class DispatchControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean private RiderLocationRedisService riderLocationRedisService;
    @MockitoBean private DispatchService dispatchService;
    @MockitoBean private OrderRepository orderRepository;
    @MockitoBean private LocationService locationService;
    @MockitoBean private JwtUtils jwtUtils;
    @MockitoBean private AuthRepository authRepository;
    @MockitoBean private RefreshTokenService refreshTokenService;

    @Test
    @DisplayName("POST /api/riders/{id}/location updates Redis GEO and forwards to SSE/Kafka for PICKED_UP order")
    void updateLocation_updatesRedisGeoAndSseForPickedUp() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        RiderLocationUpdateRequest request = new RiderLocationUpdateRequest(28.5355, 77.3910);

        Order activeOrder = Order.builder()
                .id(orderId)
                .riderId(riderId)
                .status(OrderStatus.PICKED_UP)
                .build();

        when(orderRepository.findByRiderIdOrderByCreatedAtDesc(riderId)).thenReturn(List.of(activeOrder));

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(riderLocationRedisService).updateRiderLocation(riderId, 28.5355, 77.3910);
        verify(locationService).updateRiderLocation(eq(riderId), any(LocationUpdateRequest.class));
    }

    @Test
    @DisplayName("POST /api/riders/{id}/location skips SSE/Kafka for READY order")
    void updateLocation_skipsSseForReadyOrder() throws Exception {
        UUID riderId = UUID.randomUUID();
        RiderLocationUpdateRequest request = new RiderLocationUpdateRequest(28.5355, 77.3910);

        Order readyOrder = Order.builder()
                .id(UUID.randomUUID())
                .riderId(riderId)
                .status(OrderStatus.READY)
                .build();

        when(orderRepository.findByRiderIdOrderByCreatedAtDesc(riderId)).thenReturn(List.of(readyOrder));

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());

        verify(riderLocationRedisService).updateRiderLocation(riderId, 28.5355, 77.3910);
        verifyNoInteractions(locationService);
    }

    @Test
    @DisplayName("GET /api/riders/{id}/offers returns exact contract JSON")
    void getRiderOffers_returnsContractJson() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        when(dispatchService.getPendingOffers(riderId))
                .thenReturn(new RiderOffersResponse(List.of(new RiderOfferItem(offerId, orderId))));

        mockMvc.perform(get("/api/riders/{id}/offers", riderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offers[0].offer_id").value(offerId.toString()))
                .andExpect(jsonPath("$.offers[0].order_id").value(orderId.toString()));
    }

    @Test
    @DisplayName("POST /api/riders/{id}/offers/{offerId}/accept returns 200")
    void acceptOffer_returns200() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        AcceptOfferResponse response = new AcceptOfferResponse(offerId, orderId, riderId, "ACCEPTED", Instant.now());
        when(dispatchService.acceptOffer(riderId, offerId)).thenReturn(response);

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderId, offerId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));
    }
}