package com.tomatolive.modules.rider.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.modules.dispatch.dto.AcceptOfferResponse;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.rider.dto.RiderOfferRequest;
import com.tomatolive.modules.rider.dto.RiderOfferResponse;
import com.tomatolive.modules.rider.dto.RiderOffersResponse;
import com.tomatolive.modules.rider.service.RiderOfferService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * REST controller for managing rider delivery offers.
 * Exposes both the automated evaluation contract endpoints and administrative/detailed APIs.
 */
@RestController
@RequestMapping("/api/admin/riders")
@RequiredArgsConstructor
public class RiderOfferController {

    private final RiderOfferService riderOfferService;
    private final DispatchService dispatchService;

    /**
     * Dispatches a new delivery offer to a rider.
     *
     * @param request validated payload containing orderId, riderId, and optional expiresAt
     * @return 201 Created with the persisted offer details and GlobalRecord audit fields
     */
    @PostMapping("/offers")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<RiderOfferResponse>> createOffer(
            @Valid @RequestBody RiderOfferRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(
                        GlobalApiResponse.success(
                                HttpStatus.CREATED.value(),
                                "Offer is created successfully.",
                                riderOfferService.createOffer(request)
                        )
                );
    }

    /**
     * Automated evaluation contract endpoint.
     * Returns active (pending and non-expired) offers in the exact format:
     * {@code {"offers": [{"offer_id", "order_id"}]}}.
     *
     * @param id unique identifier of the rider
     * @return 200 OK with the list of active offer items
     */
    @GetMapping("/{id}/offers")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<RiderOffersResponse>> getActiveOffersContract(@PathVariable UUID id) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Active rider offers retrieved successfully",
                        riderOfferService.getActiveOffersContract(id)
                )
        );
    }

    /**
     * Retrieves detailed active offers for a rider, including GlobalRecord audit metadata.
     *
     * @param id unique identifier of the rider
     * @return 200 OK with detailed offer responses
     */
    @GetMapping("/{id}/offers/details")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<List<RiderOfferResponse>>> getDetailedOffers(@PathVariable UUID id) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Detailed rider offers retrieved successfully",
                        riderOfferService.getDetailedOffersForRider(id)
                )
        );
    }

    /**
     * Retrieves a single non-deleted offer by its unique identifier.
     *
     * @param offerId unique identifier of the offer
     * @return 200 OK with the offer response
     */
    @GetMapping("/offers/{offerId}")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<RiderOfferResponse>> getOfferById(@PathVariable UUID offerId) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Rider offer retrieved successfully",
                        riderOfferService.getOfferById(offerId)
                )
        );
    }

    /**
     * Automated evaluation contract endpoint.
     * Atomically accepts a delivery offer for the specified rider using a Redis distributed lock
     * to prevent double assignment under concurrency.
     *
     * @param id      unique identifier of the rider
     * @param offerId unique identifier of the offer to accept
     * @return 200 OK with acceptance confirmation details
     */
    @PostMapping("/{id}/offers/{offerId}/accept")
    @PreAuthorize("hasAnyRole('RIDER', 'ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<AcceptOfferResponse>> acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId) {
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Delivery offer accepted successfully",
                        dispatchService.acceptOffer(id, offerId)
                )
        );
    }

    /**
     * Soft-deletes an offer by marking {@code isDeleted = true}
     * (automatically sets {@code deletedAt} via the GlobalRecord lifecycle hook).
     *
     * @param offerId unique identifier of the offer to delete
     * @return 204 No Content on success
     */
    @DeleteMapping("/offers/{offerId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public ResponseEntity<GlobalApiResponse<Void>> softDeleteOffer(@PathVariable UUID offerId) {
        riderOfferService.softDeleteOffer(offerId);
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.NO_CONTENT.value(),
                        "Rider offer deleted successfully"
                )
        );
    }
}