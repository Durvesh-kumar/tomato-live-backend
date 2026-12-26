package com.tomatolive.modules.order.repository;

import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    List<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<Order> findByRiderIdOrderByCreatedAtDesc(UUID riderId);

    Optional<Order> findByIdempotencyKey(String idempotencyKey);

    @Query(value = "SELECT * FROM orders WHERE id = CAST(:id AS uuid)", nativeQuery = true)
    Optional<Order> findRawByIdString(@Param("id") String id);

    // Atomic First-Accept-Wins DB update
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Order o
        SET o.riderId = :riderId, o.status = :newStatus
        WHERE o.id = :orderId
          AND o.status = :expectedStatus
          AND o.riderId IS NULL
    """)
    int assignRiderIfSearching(
            @Param("orderId") UUID orderId,
            @Param("riderId") UUID riderId,
            @Param("expectedStatus") OrderStatus expectedStatus,
            @Param("newStatus") OrderStatus newStatus
    );
}