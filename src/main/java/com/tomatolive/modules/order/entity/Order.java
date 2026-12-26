package com.tomatolive.modules.order.entity;

import com.tomatolive.common.entity.GlobalRecord; // Update package path if needed
import com.tomatolive.modules.order.enums.OrderStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.SuperBuilder;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "orders", indexes = {
        @Index(name = "idx_orders_customer_id", columnList = "customerId"),
        @Index(name = "idx_orders_rider_id", columnList = "riderId"),
        @Index(name = "idx_orders_status", columnList = "status")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder(toBuilder = true) // Required for Builder inheritance with GlobalRecord
public class Order extends GlobalRecord {

    @Column(nullable = false)
    private UUID customerId;

    @Column(nullable = false)
    private UUID restaurantId;

    // Initially null; populated when the first rider accepts the order
    private UUID riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private OrderStatus status = OrderStatus.PLACED;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal totalAmount;

    // Restaurant coordinates (used for 5 km rider dispatch / Redis GeoSearch)
    @Column(nullable = false)
    private Double restaurantLat;

    @Column(nullable = false)
    private Double restaurantLng;

    // Customer delivery coordinates
    @Column(nullable = false)
    private Double deliveryLat;

    @Column(nullable = false)
    private Double deliveryLng;

    @Column(length = 500)
    private String deliveryAddress;

    // Prevents duplicate orders when the same Idempotency-Key header is retried
    @Column(name = "idempotency_key", unique = true, length = 128)
    private String idempotencyKey;

    // Optimistic locking to prevent race conditions during concurrent rider accepts
    @Version
    private Long version;
}