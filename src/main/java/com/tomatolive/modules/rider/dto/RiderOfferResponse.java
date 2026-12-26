package com.tomatolive.modules.rider.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomatolive.modules.rider.entity.RiderOffer;
import com.tomatolive.modules.rider.enums.OfferStatus;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Detailed response payload representing a rider delivery offer,
 * including global audit and soft-delete metadata.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RiderOfferResponse {

    /**
     * Unique identifier of the offer (serialized as "offer_id").
     */
    @JsonProperty("offer_id")
    private UUID id;

    /**
     * Unique identifier of the associated order (serialized as "order_id").
     */
    @JsonProperty("order_id")
    private UUID orderId;

    /**
     * Unique identifier of the rider assigned to this offer (serialized as "rider_id").
     */
    @JsonProperty("rider_id")
    private UUID riderId;

    /**
     * Current lifecycle status of the offer (PENDING, ACCEPTED, EXPIRED, REJECTED).
     */
    private OfferStatus status;

    /**
     * Timestamp after which this offer is no longer valid for acceptance.
     */
    private Instant expiresAt;

    // GlobalRecord audit and soft-delete fields
    private Instant createdAt;
    private Instant updatedAt;
    private boolean deleted;
    private Instant deletedAt;

    /**
     * Maps a {@link RiderOffer} entity to its corresponding {@link RiderOfferResponse} DTO.
     *
     * @param offer the persisted rider offer entity
     * @return the mapped response DTO
     */
    public static RiderOfferResponse fromEntity(RiderOffer offer) {
        return RiderOfferResponse.builder()
                .id(offer.getId())
                .orderId(offer.getOrderId())
                .riderId(offer.getRiderId())
                .status(offer.getStatus())
                .expiresAt(offer.getExpiresAt())
                .createdAt(offer.getCreatedAt())
                .updatedAt(offer.getUpdatedAt())
                .deleted(offer.isDeleted())
                .deletedAt(offer.getDeletedAt())
                .build();
    }
}