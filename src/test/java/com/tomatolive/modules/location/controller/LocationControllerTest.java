package com.tomatolive.modules.location.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import com.tomatolive.modules.location.dto.LocationResponse;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;
import com.tomatolive.modules.location.service.LocationService;
import com.tomatolive.modules.location.service.LocationSseService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(LocationController.class)
@AutoConfigureMockMvc(addFilters = false)
class LocationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean private LocationService locationService;
    @MockitoBean private LocationSseService locationSseService;
    @MockitoBean private JwtUtils jwtUtils;
    @MockitoBean private AuthRepository authRepository;
    @MockitoBean private RefreshTokenService refreshTokenService;

    @Test
    @DisplayName("POST /api/admin/riders/{riderId}/location returns 200")
    void updateRiderLocation_adminPath_returns200() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        LocationUpdateRequest req = new LocationUpdateRequest(orderId, 28.5355, 77.3910);
        LocationResponse res = LocationResponse.builder()
                .orderId(orderId).riderId(riderId).lat(28.5355).lng(77.3910).updatedAt(Instant.now()).build();

        when(locationService.updateRiderLocation(eq(riderId), any(LocationUpdateRequest.class))).thenReturn(res);

        mockMvc.perform(post("/api/admin/riders/{riderId}/location", riderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order_id").value(orderId.toString()));
    }

    @Test
    @DisplayName("GET /api/orders/{orderId}/location returns cached location")
    void getLastKnownLocation_returns200() throws Exception {
        UUID orderId = UUID.randomUUID();
        LocationResponse res = LocationResponse.builder()
                .orderId(orderId).riderId(UUID.randomUUID()).lat(28.5355).lng(77.3910).updatedAt(Instant.now()).build();

        when(locationService.getLastKnownLocation(orderId)).thenReturn(res);

        mockMvc.perform(get("/api/orders/{orderId}/location", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lat").value(28.5355));
    }

    @Test
    @DisplayName("GET /api/orders/{orderId}/track opens SSE stream")
    void trackOrder_opensSseStream() throws Exception {
        UUID orderId = UUID.randomUUID();
        when(locationSseService.subscribe(orderId)).thenReturn(new SseEmitter(60_000L));

        mockMvc.perform(get("/api/orders/{orderId}/track", orderId)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk());
    }
}