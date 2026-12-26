package com.tomatolive.modules.rider.entity;

import com.tomatolive.common.entity.GlobalRecord;
import com.tomatolive.modules.rider.enums.OfferStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "rider_offers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder(toBuilder = true)
public class RiderOffer extends GlobalRecord {

    @Column(nullable = false)
    private UUID orderId;

    @Column(nullable = false)
    private UUID riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private OfferStatus status = OfferStatus.PENDING;

    @Column(nullable = false)
    private Instant expiresAt;

    @PrePersist
    protected void onOfferCreate() {
        if (this.expiresAt == null) {
            this.expiresAt = Instant.now().plusSeconds(30); // 30s timeout
        }
    }
}