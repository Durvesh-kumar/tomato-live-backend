package com.tomatolive.modules.support.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.modules.support.dto.SupportAskRequest;
import com.tomatolive.modules.support.dto.SupportAskResponse;
import com.tomatolive.modules.support.service.SupportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@RequiredArgsConstructor
@Tag(name = "AI Support", description = "Grounded order support and delay classification")
public class SupportController {

    private final SupportService supportService;

    @PostMapping("/ask")
    @Operation(summary = "Ask about an order", description = "Answers order status and delay questions using real order data")
    public ResponseEntity<GlobalApiResponse<SupportAskResponse>> ask(
            @Valid @RequestBody SupportAskRequest request) {

        SupportAskResponse response = supportService.askSupport(request);
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Support response generated successfully.",
                        response
                )
        );
    }
}