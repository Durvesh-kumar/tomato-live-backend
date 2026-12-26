package com.tomatolive.modules.rider.service;

import com.tomatolive.modules.rider.dto.AcceptOfferResponse;
import com.tomatolive.modules.rider.dto.RiderOfferRequest;
import com.tomatolive.modules.rider.dto.RiderOfferResponse;
import com.tomatolive.modules.rider.dto.RiderOffersResponse;

import java.util.List;
import java.util.UUID;

/**
 * Business contract for dispatching, querying, accepting, and soft-deleting rider offers.
 */
public interface RiderOfferService {

    /**
     * Creates and dispatches a new delivery offer to a rider.
     */
    RiderOfferResponse createOffer(RiderOfferRequest request);

    /**
     * Retrieves a single offer by ID with full audit metadata.
     */
    RiderOfferResponse getOfferById(UUID offerId);

    /**
     * Returns active offers in the exact contract format:
     * {@code {"offers": [{"offer_id", "order_id"}]}}.
     */
    RiderOffersResponse getActiveOffersContract(UUID riderId);

    /**
     * Returns detailed active offers (including GlobalRecord audit fields) for a rider.
     */
    List<RiderOfferResponse> getDetailedOffersForRider(UUID riderId);

    /**
     * Atomically accepts a delivery offer using a Redis distributed lock
     * to guarantee zero double assignment under concurrency.
     */
    AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId);

    /**
     * Soft-deletes an offer by setting {@code isDeleted = true}
     * (automatically synchronizes {@code deletedAt} via GlobalRecord lifecycle hook).
     */
    void softDeleteOffer(UUID offerId);
}