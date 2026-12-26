package com.tomatolive.modules.dispatch.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;


/**
 * Manages real-time rider geolocation indexing, 60-second online heartbeat tracking,
 * and distributed order-acceptance locking in Redis.
 * Uses a single dependency ({@link RedisTemplate}) to keep the dispatch layer
 * lightweight and decoupled from the Order module.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiderLocationRedisService {

    // Redis Geo sorted set storing live GPS coordinates of active riders
    private static final String ACTIVE_RIDERS_GEO_KEY = "riders:geo:active";

    // Heartbeat key prefix for automatic offline detection when a rider is silent for 60s
    private static final String RIDER_ONLINE_PREFIX = "rider:online:";
    private static final Duration RIDER_ONLINE_TTL = Duration.ofSeconds(60);

    // Key prefix for short-lived distributed locks used in First-Accept-Wins assignment
    private static final String ORDER_LOCK_PREFIX = "order:lock:";
    private static final Duration ORDER_LOCK_TTL = Duration.ofSeconds(15);

    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * Adds or updates a rider's live GPS position in Redis Geo and refreshes
     * their 60-second online heartbeat TTL.
     * Note: Redis {@link Point} expects coordinates in (longitude, latitude) order.
     *
     * @param riderId unique identifier of the rider
     * @param lat     current latitude of the rider
     * @param lng     current longitude of the rider
     */
    public void updateRiderLocation(UUID riderId, double lat, double lng) {
        redisTemplate.opsForGeo().add(
                ACTIVE_RIDERS_GEO_KEY,
                new Point(lng, lat),
                riderId.toString()
        );

        // Refresh heartbeat; if no ping arrives within 60s, the key expires (rider goes offline)
        redisTemplate.opsForValue().set(
                RIDER_ONLINE_PREFIX + riderId,
                true,
                RIDER_ONLINE_TTL
        );
    }

    /**
     * Checks whether a rider has sent a location ping within the last 60 seconds.
     *
     * @param riderId unique identifier of the rider
     * @return {@code true} if the rider is currently online; {@code false} otherwise
     */
    public boolean isRiderOnline(UUID riderId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(RIDER_ONLINE_PREFIX + riderId));
    }

    /**
     * Removes a rider from the active geo index and deletes their online heartbeat key
     * when they explicitly go offline or become unavailable.
     *
     * @param riderId unique identifier of the rider to remove
     */
    public void removeRider(UUID riderId) {
        redisTemplate.opsForGeo().remove(ACTIVE_RIDERS_GEO_KEY, riderId.toString());
        redisTemplate.delete(RIDER_ONLINE_PREFIX + riderId);
    }

    /**
     * Finds active, online riders within the specified radius of a restaurant, ordered nearest first.
     * Automatically filters out riders whose 60-second heartbeat has expired.
     *
     * @param restaurantLat latitude of the restaurant
     * @param restaurantLng longitude of the restaurant
     * @param radiusKm      search radius in kilometers (e.g., 5.0)
     * @param limit         maximum number of nearby riders to return (e.g., 100)
     * @return list of online rider UUIDs sorted by ascending distance; empty if none are found
     */
    public List<UUID> findNearbyRiders(double restaurantLat, double restaurantLng, double radiusKm, int limit) {
        // Construct circular search area centered at the restaurant (lng first, lat second)
        Circle searchArea = new Circle(
                new Point(restaurantLng, restaurantLat),
                new Distance(radiusKm, Metrics.KILOMETERS)
        );

        // Return distances, sort closest riders first, and cap result size for dispatch fan-out
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs
                .newGeoRadiusArgs()
                .includeDistance()
                .sortAscending()
                .limit(limit);

        GeoResults<RedisGeoCommands.GeoLocation<Object>> results =
                redisTemplate.opsForGeo().radius(ACTIVE_RIDERS_GEO_KEY, searchArea, args);

        if (results == null || results.getContent().isEmpty()) {
            return Collections.emptyList();
        }

        return results.getContent().stream()
                .map(GeoResult::getContent)
                .map(loc -> loc.getName().toString())
                // Exclude riders whose 60-second online heartbeat key has expired
                .filter(id -> Boolean.TRUE.equals(redisTemplate.hasKey(RIDER_ONLINE_PREFIX + id)))
                .map(UUID::fromString)
                .toList();
    }

    /**
     * Attempts to atomically acquire a distributed lock for accepting an order (SETNX semantics).
     * Guarantees that only the first rider to accept wins under concurrent requests.
     *
     * @param orderId unique identifier of the order being accepted
     * @param riderId unique identifier of the rider attempting acceptance
     * @return {@code true} if this rider acquired the lock; {@code false} if already locked
     */
    public boolean tryLockOrderForAccept(UUID orderId, UUID riderId) {
        String lockKey = ORDER_LOCK_PREFIX + orderId;
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(lockKey, riderId.toString(), ORDER_LOCK_TTL);
        return Boolean.TRUE.equals(acquired);
    }

    /**
     * Safely releases the distributed order lock only if it is still owned by the given rider.
     * Prevents a slow thread whose lock already expired from accidentally deleting another rider's lock.
     *
     * @param orderId unique identifier of the order whose lock should be released
     * @param riderId unique identifier of the rider releasing the lock
     */
    public void releaseOrderLock(UUID orderId, UUID riderId) {
        String lockKey = ORDER_LOCK_PREFIX + orderId;
        Object currentOwner = redisTemplate.opsForValue().get(lockKey);
        if (currentOwner != null && riderId.toString().equals(currentOwner.toString())) {
            redisTemplate.delete(lockKey);
        }
    }
}