package com.tomatolive.modules.order.enums;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/**
 * Defines order lifecycle states and enforces strict state-machine transitions.
 */
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED;

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS =
            new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(PLACED, Set.of(ACCEPTED, CANCELLED));
        ALLOWED_TRANSITIONS.put(ACCEPTED, Set.of(READY, CANCELLED));
        ALLOWED_TRANSITIONS.put(READY, Set.of(PICKED_UP));
        ALLOWED_TRANSITIONS.put(PICKED_UP, Set.of(DELIVERED));
        ALLOWED_TRANSITIONS.put(DELIVERED, Set.of());
        ALLOWED_TRANSITIONS.put(CANCELLED, Set.of());
    }

    /**
     * Checks whether moving from the current status to {@code next} is a legal transition.
     */
    public boolean canTransitionTo(OrderStatus next) {
        if (next == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(next);
    }
}