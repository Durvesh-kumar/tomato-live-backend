package com.tomatolive.modules.notification.service;


import com.tomatolive.common.dto.NotificationEvent;

public interface NotificationService {
    void sendOtp(NotificationEvent event);
}