package com.tomatolive.modules.support.dto;

import com.tomatolive.modules.support.enums.DelayReason;
import lombok.Builder;

import java.util.UUID;

@Builder
public record SupportAskResponse (
        UUID orderId,
        String currentStatus,
        String answer,
        DelayReason delayReason,
        Integer estimatedEtaMinutes,
        boolean grounded // Confirms answer is derived from real order data
) { }