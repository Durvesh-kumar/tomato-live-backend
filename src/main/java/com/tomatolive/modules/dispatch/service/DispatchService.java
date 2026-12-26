package com.tomatolive.modules.dispatch.service;

import com.tomatolive.modules.dispatch.dto.AcceptOfferResponse;
import com.tomatolive.modules.dispatch.dto.RiderOffersResponse;

import java.util.List;
import java.util.UUID;

/**
 * Service interface defining core order dispatch operations:
 * creating timed rider offers, listing active offers, and atomic acceptance.
 */
public interface DispatchService {

    /**
     * Creates a 30-second PENDING offer for the next eligible nearby rider
     * who has not already been offered this order.
     */
    void createOfferForNextRider(UUID orderId, List<UUID> candidateRiderIds);

    /**
     * Returns all active, non-expired pending offers for the given rider.
     */
    RiderOffersResponse getPendingOffers(UUID riderId);

    /**
     * Atomically accepts a pending offer using Redis distributed locking
     * and conditional PostgreSQL updates to prevent double assignment.
     */
    AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId);
}