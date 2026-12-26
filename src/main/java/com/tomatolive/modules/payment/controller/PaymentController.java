package com.tomatolive.modules.payment.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.modules.payment.dto.PaymentInitiateRequest;
import com.tomatolive.modules.payment.dto.PaymentResponse;
import com.tomatolive.modules.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * REST controller for managing payment initiation, retrieval,
 * and gateway webhook callbacks in TomatoLive.
 */
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Tag(name = "Payments", description = "APIs for initiating payments, checking status, and processing webhooks")
public class PaymentController {

    private final PaymentService paymentService;

    /**
     * Initiates an idempotent payment transaction for an order.
     */
    @PostMapping("/initiate")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(summary = "Initiate a payment", description = "Creates a pending payment idempotently using the selected gateway provider")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Payment initiated successfully"),
            @ApiResponse(responseCode = "400", description = "Invalid payment request or unsupported provider"),
            @ApiResponse(responseCode = "403", description = "Forbidden - requires CUSTOMER role")
    })
    public ResponseEntity<GlobalApiResponse<PaymentResponse>> initiatePayment(
            @Valid @RequestBody PaymentInitiateRequest request) {

        PaymentResponse response = paymentService.initiatePayment(request);

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Payment initiated successfully.",
                        response
                )
        );
    }

    /**
     * Retrieves the payment details associated with a specific order.
     */
    @GetMapping("/orders/{orderId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN', 'MANAGER')")
    @Operation(summary = "Get payment by order ID", description = "Fetches payment status and transaction details for the given order")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Payment retrieved successfully"),
            @ApiResponse(responseCode = "403", description = "Forbidden - not authorized to view this payment"),
            @ApiResponse(responseCode = "404", description = "Payment not found for the given order ID")
    })
    public ResponseEntity<GlobalApiResponse<PaymentResponse>> getPaymentByOrderId(
            @PathVariable UUID orderId
    ) {

        PaymentResponse response = paymentService.getPaymentByOrderId(orderId);

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Payment retrieved successfully.",
                        response
                )
        );
    }

    /**
     * Receives and verifies asynchronous webhook callbacks from the payment gateway.
     * Note: This endpoint must be configured with permitAll() in SecurityConfig since
     * authenticity is verified via HMAC-SHA256 X-Signature header.
     */
    @PostMapping("/webhook")
    @Operation(
            summary = "Process payment webhook",
            description = "Verifies HMAC-SHA256 X-Signature header against raw body, checks replay idempotency, updates payment status, and publishes Kafka event."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Webhook processed (or safely ignored on replay)"),
            @ApiResponse(responseCode = "400", description = "Malformed webhook payload or missing required fields"),
            @ApiResponse(responseCode = "401", description = "Unauthorized - invalid or expired X-Signature"),
            @ApiResponse(responseCode = "404", description = "Payment not found for the provided order_id")
    })
    public ResponseEntity<GlobalApiResponse<PaymentResponse>> handleWebhook(
            @Parameter(description = "HMAC signature header in format: t=<unix_seconds>,v1=<hex>")
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader,
            @RequestBody String rawBody
    ) {

        PaymentResponse response = paymentService.handleWebhook(rawBody, signatureHeader);

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Webhook processed successfully.",
                        response
                )
        );
    }
}