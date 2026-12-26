package com.tomatolive.modules.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import com.tomatolive.modules.support.controller.SupportController;
import com.tomatolive.modules.support.dto.SupportAskRequest;
import com.tomatolive.modules.support.dto.SupportAskResponse;
import com.tomatolive.modules.support.enums.DelayReason;
import com.tomatolive.modules.support.service.SupportService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SupportController.class)
@AutoConfigureMockMvc(addFilters = false)
class SupportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean
    private SupportService supportService;

    @MockitoBean
    private JwtUtils jwtUtils;

    @MockitoBean
    private AuthRepository authRepository;
    @MockitoBean
    private RefreshTokenService refreshTokenService;

    @Test
    @DisplayName("POST /api/support/ask - Should return grounded support response")
    void askSupport_shouldReturnOkWithGroundedResponse() throws Exception {
        UUID orderId = UUID.randomUUID();

        SupportAskRequest request = SupportAskRequest.builder()
                .orderId(orderId)
                .question("Where is my order?")
                .build();

        SupportAskResponse response = SupportAskResponse.builder()
                .orderId(orderId)
                .currentStatus("PICKED_UP")
                .answer("Your order is currently in PICKED_UP status. Estimated delivery in ~12 minutes.")
                .delayReason(DelayReason.NO_DELAY)
                .estimatedEtaMinutes(12)
                .grounded(true)
                .build();

        when(supportService.askSupport(any(SupportAskRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/support/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.data.currentStatus").value("PICKED_UP"))
                .andExpect(jsonPath("$.data.delayReason").value("NO_DELAY"))
                .andExpect(jsonPath("$.data.estimatedEtaMinutes").value(12))
                .andExpect(jsonPath("$.data.grounded").value(true));
    }

    @Test
    @DisplayName("POST /api/support/ask - Should return 400 when question is blank")
    void askSupport_shouldReturnBadRequest_whenQuestionMissing() throws Exception {
        SupportAskRequest invalidRequest = SupportAskRequest.builder()
                .orderId(UUID.randomUUID())
                .question("")
                .build();

        mockMvc.perform(post("/api/support/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest());
    }
}