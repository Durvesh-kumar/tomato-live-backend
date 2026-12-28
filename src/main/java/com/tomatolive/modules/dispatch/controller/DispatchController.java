package com.tomatolive.modules.dispatch.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.common.security.UserPrincipal;
import com.tomatolive.modules.dispatch.dto.AcceptOfferResponse;
import com.tomatolive.modules.dispatch.dto.RiderLocationUpdateRequest;
import com.tomatolive.modules.dispatch.dto.RiderOffersResponse;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;
import com.tomatolive.modules.location.service.LocationService;
import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * REST API endpoints for rider location ingestion, offer retrieval, and atomic order acceptance.
 */
@RestController
@RequestMapping("/api/riders")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(
        name = "Dispatch & Rider Offers",
        description = "Endpoints for high-frequency rider GPS location pings (Redis GEO with 60s offline TTL), " +
                "fetching pending dispatch offers, and atomic First-Accept-Wins order acceptance."
)
public class DispatchController {

    private final RiderLocationRedisService riderLocationRedisService;
    private final DispatchService dispatchService;
    private final OrderRepository orderRepository;
    private final LocationService locationService;

    @Operation(
            summary = "Update rider GPS location",
            description = "Stores the rider's latest coordinates in Redis Geo (`riders:geo:active`) and refreshes " +
                    "their 60-second online heartbeat key. Riders silent for more than 60 seconds are automatically " +
                    "treated as offline and excluded from dispatch proximity queries."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Location updated and online heartbeat refreshed."),
            @ApiResponse(responseCode = "400", description = "Invalid latitude or longitude values."),
            @ApiResponse(responseCode = "401", description = "Unauthorized or invalid JWT token.")
    })
    @PostMapping("/{id}/location")
    public ResponseEntity<GlobalApiResponse<Void>> updateLocation(
            @Parameter(description = "Unique identifier of the rider.", required = true)
            @PathVariable("id") UUID riderId,
            @Valid @RequestBody RiderLocationUpdateRequest request,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        ensureRiderOwnership(riderId, currentUser);
        riderLocationRedisService.updateRiderLocation(riderId, request.lat(), request.lng());

        List<Order> rederOrders = orderRepository.findByRiderIdOrderByCreatedAtDesc(riderId);
        for(Order order : rederOrders){
            if(order.getStatus() == OrderStatus.PICKED_UP){
                locationService.updateRiderLocation(
                        riderId,
                        new LocationUpdateRequest(order.getId(), request.lat(), request.lng())
                );
            }
        }
        return ResponseEntity.ok(
                GlobalApiResponse.success(200, "Rider location updated successfully", null)
        );
    }

    @Operation(
            summary = "Get pending dispatch offers for a rider",
            description = "Returns all active, non-expired dispatch offers currently assigned to the rider. " +
                    "Response format strictly matches `{\"offers\": [{\"offer_id\": \"...\", \"order_id\": \"...\"}]}`."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Pending offers retrieved successfully."),
            @ApiResponse(responseCode = "401", description = "Unauthorized or invalid JWT token.")
    })
    @GetMapping("/{id}/offers")
    public ResponseEntity<RiderOffersResponse> getRiderOffers(
            @Parameter(description = "Unique identifier of the rider.", required = true)
            @PathVariable("id") UUID riderId,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        ensureRiderOwnership(riderId, currentUser);
        return ResponseEntity.ok(dispatchService.getPendingOffers(riderId));
    }

    @Operation(
            summary = "Accept a dispatch offer (Atomic First-Accept-Wins)",
            description = """
                    Atomically accepts a pending dispatch offer within its 30-second validity window.
                    Concurrency safety is guaranteed using two layers:
                    1. **Redis Distributed Lock (`SETNX` with 15s TTL):** Blocks parallel acceptance attempts on the same order.
                    2. **PostgreSQL Conditional Atomic Updates:** Ensures zero double assignment (`WHERE rider_id IS NULL`)
                       and enforces rider capacity limits (`WHERE active_orders < capacity`).

                    If the offer has expired (after 30s) or was already taken by another rider, a `409 Conflict` is returned.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Offer accepted and order assigned to the rider."),
            @ApiResponse(responseCode = "401", description = "Unauthorized or invalid JWT token."),
            @ApiResponse(responseCode = "403", description = "Offer does not belong to this rider."),
            @ApiResponse(responseCode = "404", description = "Offer not found."),
            @ApiResponse(responseCode = "409", description = "Offer expired, rider capacity full, or order already assigned.")
    })
    @PostMapping("/{id}/offers/{offerId}/accept")
    public ResponseEntity<GlobalApiResponse<AcceptOfferResponse>> acceptOffer(
            @Parameter(description = "Unique identifier of the rider.", required = true)
            @PathVariable("id") UUID riderId,
            @Parameter(description = "Unique identifier of the dispatch offer.", required = true)
            @PathVariable("offerId") UUID offerId,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        ensureRiderOwnership(riderId, currentUser);
        AcceptOfferResponse response = dispatchService.acceptOffer(riderId, offerId);
        return ResponseEntity.ok(
                GlobalApiResponse.success(200, "Order accepted and assigned successfully", response)
        );
    }

    private void ensureRiderOwnership(UUID pathRiderId, UserPrincipal currentUser){
        if(currentUser == null){
            throw new ForbiddenException(
                    "ACCESS_DENIED",
                    "Authentication required"
            );
        }

        if (!currentUser.isPrivileged() && !pathRiderId.equals(currentUser.getId())){
            throw new ForbiddenException(
                    "ACCESS_DENIED",
                    "You can only access or modify your own rider data"
            );
        }
    }
}