package com.tomatolive.modules.notification.channel.email;

import com.tomatolive.common.dto.NotificationEvent;

public interface EmailStrategy {
    boolean supports(NotificationEvent request);

    void send(NotificationEvent request);
}