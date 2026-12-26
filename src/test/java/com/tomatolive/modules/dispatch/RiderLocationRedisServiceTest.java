package com.tomatolive.modules.dispatch;

import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.geo.*;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RiderLocationRedisServiceTest {

    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private GeoOperations<String, Object> geoOperations;
    @Mock private ValueOperations<String, Object> valueOperations;

    private RiderLocationRedisService service;

    @BeforeEach
    void setUp() {
        service = new RiderLocationRedisService(redisTemplate);
        lenient().when(redisTemplate.opsForGeo()).thenReturn(geoOperations);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    @DisplayName("updateRiderLocation stores geo point (lng, lat) and sets 60s heartbeat TTL")
    void updateRiderLocation_setsGeoAnd60sTtl() {
        UUID riderId = UUID.randomUUID();
        service.updateRiderLocation(riderId, 28.5355, 77.3910);

        verify(geoOperations).add(eq("riders:geo:active"), eq(new Point(77.3910, 28.5355)), eq(riderId.toString()));
        verify(valueOperations).set(eq("rider:online:" + riderId), eq(true), eq(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("isRiderOnline returns true when heartbeat key exists")
    void isRiderOnline_returnsTrueWhenKeyExists() {
        UUID riderId = UUID.randomUUID();
        when(redisTemplate.hasKey("rider:online:" + riderId)).thenReturn(true);

        assertThat(service.isRiderOnline(riderId)).isTrue();
    }

    @Test
    @DisplayName("findNearbyRiders filters out offline riders whose 60s heartbeat expired")
    void findNearbyRiders_filtersOfflineRiders() {
        UUID onlineRider = UUID.randomUUID();
        UUID offlineRider = UUID.randomUUID();

        GeoResult<RedisGeoCommands.GeoLocation<Object>> r1 = new GeoResult<>(
                new RedisGeoCommands.GeoLocation<>(onlineRider.toString(), new Point(77.39, 28.53)),
                new Distance(1.0, Metrics.KILOMETERS));
        GeoResult<RedisGeoCommands.GeoLocation<Object>> r2 = new GeoResult<>(
                new RedisGeoCommands.GeoLocation<>(offlineRider.toString(), new Point(77.40, 28.54)),
                new Distance(2.0, Metrics.KILOMETERS));

        when(geoOperations.radius(eq("riders:geo:active"), any(Circle.class), any(RedisGeoCommands.GeoRadiusCommandArgs.class)))
                .thenReturn(new GeoResults<>(List.of(r1, r2)));
        when(redisTemplate.hasKey("rider:online:" + onlineRider)).thenReturn(true);
        when(redisTemplate.hasKey("rider:online:" + offlineRider)).thenReturn(false);

        List<UUID> nearby = service.findNearbyRiders(28.5355, 77.3910, 5.0, 10);

        assertThat(nearby).containsExactly(onlineRider);
    }

    @Test
    @DisplayName("tryLockOrderForAccept uses SETNX with 15s TTL")
    void tryLockOrderForAccept_usesSetNx() {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        when(valueOperations.setIfAbsent("order:lock:" + orderId, riderId.toString(), Duration.ofSeconds(15)))
                .thenReturn(true);

        assertThat(service.tryLockOrderForAccept(orderId, riderId)).isTrue();
    }

    @Test
    @DisplayName("releaseOrderLock deletes lock only if owned by same rider")
    void releaseOrderLock_deletesOnlyIfOwner() {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        when(valueOperations.get("order:lock:" + orderId)).thenReturn(riderId.toString());

        service.releaseOrderLock(orderId, riderId);

        verify(redisTemplate).delete("order:lock:" + orderId);
    }
}