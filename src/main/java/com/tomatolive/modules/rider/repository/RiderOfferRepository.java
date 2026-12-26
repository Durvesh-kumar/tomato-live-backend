package com.tomatolive.modules.rider.repository;


import com.tomatolive.modules.rider.entity.RiderOffer;
import com.tomatolive.modules.rider.enums.OfferStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Data access layer for managing {@link RiderOffer} entities with soft-delete awareness.
 */
@Repository
public interface RiderOfferRepository extends JpaRepository<RiderOffer, UUID> {

    /**
     * Retrieves an active (non-deleted) offer by its unique ID.
     */
    Optional<RiderOffer> findByIdAndDeletedFalse(UUID id);

    /**
     * Retrieves an active offer scoped to a specific rider.
     */
    Optional<RiderOffer> findByIdAndRiderIdAndDeletedFalse(UUID offerId, UUID riderId);

    /**
     * Retrieves all non-expired, pending, non-deleted offers for a given rider.
     */
    List<RiderOffer> findByRiderIdAndStatusAndExpiresAtAfterAndDeletedFalse(
            UUID riderId, OfferStatus status, Instant now);

    /**
     * Checks whether a pending offer already exists for a given order and rider.
     */
    boolean existsByOrderIdAndRiderIdAndStatusAndDeletedFalse(
            UUID orderId, UUID riderId, OfferStatus status);

    /**
     * Expires all other pending offers for the same order once one rider accepts it.
     *
     * @param orderId         the order ID being assigned
     * @param acceptedOfferId the offer ID that won the assignment
     * @return number of competing offers marked as EXPIRED
     */
    @Modifying
    @Query("UPDATE RiderOffer o SET o.status = 'EXPIRED' " +
            "WHERE o.orderId = :orderId AND o.id <> :acceptedOfferId " +
            "AND o.status = 'PENDING' AND o.deleted = false")
    int expireOtherOffersForOrder(
            @Param("orderId") UUID orderId,
            @Param("acceptedOfferId") UUID acceptedOfferId);
}