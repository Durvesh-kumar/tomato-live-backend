package com.tomatolive.modules.location.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.modules.location.dto.LocationResponse;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;
import com.tomatolive.modules.location.service.LocationService;
import com.tomatolive.modules.location.service.LocationSseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Tag(
        name = "Live Tracking & Location",
        description = "Rider GPS location updates, Redis-cached last-known location lookup, and Kafka + SSE live order tracking."
)
public class LocationController {

    private final LocationService locationService;
    private final LocationSseService locationSseService;

    @Operation(
            summary = "Update rider live location",
            description = "Caches the latest coordinates in Redis (via CacheManager under 'order:location') and publishes a location event to Kafka for real-time SSE broadcasting."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Location cached and published to Kafka",
                    content = @Content(schema = @Schema(implementation = LocationResponse.class))),
            @ApiResponse(responseCode = "400", description = "Invalid coordinates or request body"),
            @ApiResponse(responseCode = "403", description = "Insufficient role permissions")
    })
    @PostMapping("/admin/riders/{riderId}/location")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<LocationResponse>> updateRiderLocation(
            @PathVariable UUID riderId,
            @Valid @RequestBody LocationUpdateRequest request) {

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Rider location updated successfully",
                        locationService.updateRiderLocation(riderId, request)
                )
        );
    }

    @Operation(
            summary = "Get last known rider location (Cached)",
            description = "Reads the latest rider coordinates directly from Redis cache ('order:location') without hitting the database."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Last known location retrieved from Redis cache",
                    content = @Content(schema = @Schema(implementation = LocationResponse.class))),
            @ApiResponse(responseCode = "404", description = "No cached location found for this order"),
            @ApiResponse(responseCode = "403", description = "Insufficient role permissions")
    })
    @GetMapping("/orders/{orderId}/location")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RIDER', 'ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<LocationResponse>> getLastKnownLocation(@PathVariable UUID orderId) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Last known order location retrieved successfully",
                        locationService.getLastKnownLocation(orderId)
                )
        );
    }

    @Operation(
            summary = "Subscribe to live order tracking (SSE Stream)",
            description = "Opens a Server-Sent Events (SSE) stream. Immediately replays the last known location from Redis cache on connect, then pushes real-time updates consumed from Kafka."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "SSE tracking stream opened (text/event-stream)"),
            @ApiResponse(responseCode = "403", description = "Insufficient role permissions")
    })
    @GetMapping(value = "/orders/{orderId}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RIDER', 'ADMIN', 'MANAGER')")
    public SseEmitter trackOrder(@PathVariable UUID orderId) {
        return locationSseService.subscribe(orderId);
    }
}