package com.tomatolive.modules.notification.channel.email.Strategy;

import com.tomatolive.modules.notification.channel.email.EmailChannelService;
import com.tomatolive.modules.notification.channel.email.EmailStrategy;
import com.tomatolive.common.dto.NotificationEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Strategy implementation for sending One-Time Password (OTP) verification emails.
 */
@Component
@RequiredArgsConstructor
public class UserOtpVerificationEmailStrategy implements EmailStrategy {

    private static final String TEMPLATE_NAME = "OTP_VERIFICATION";
    private static final String SUBJECT = "User OTP Verification";

    /**
     * Dynamic HTML body template injected into the master email prototype.
     */
    private static final String HTML_BODY_TEMPLATE = """
            <div style="padding: 28px 24px; font-family: Arial, sans-serif; color: #1e293b; background-color: #ffffff; line-height: 1.6;">
                <p style="margin: 0 0 12px 0; font-size: 15px;">Hello <strong>%s</strong>,</p>
                <p style="margin: 0 0 16px 0; font-size: 14px; color: #475569;">
                    Your One-Time Password (OTP) for <strong>Tomato Live</strong> verification is:
                </p>
                <div style="background-color: #fff1f2; border: 1px dashed #E23744; border-radius: 8px; padding: 16px; text-align: center; margin: 20px 0;">
                    <span style="font-size: 28px; font-weight: 700; letter-spacing: 6px; color: #E23744;">%s</span>
                </div>
                <p style="margin: 0 0 12px 0; font-size: 14px; color: #475569;">
                    This OTP is valid for <strong>%s minutes</strong>.
                </p>
                <p style="margin: 16px 0 0 0; font-size: 12px; color: #64748b;">
                    For your security, please do not share this code with anyone. If you did not request this, you can safely ignore this email.
                </p>
            </div>
            """;

    private final EmailChannelService emailChannelService;

    @Override
    public boolean supports(NotificationEvent event) {
        return event != null
                && event.templateName() != null
                && TEMPLATE_NAME.equalsIgnoreCase(String.valueOf(event.templateName()));
    }

    @Override
    public void send(NotificationEvent event) {
        if (event.payload() == null || !event.payload().containsKey("message")) {
            throw new IllegalArgumentException("OTP is required for OTP_VERIFICATION template");
        }
        if (event.recipient() == null || event.recipient().isBlank()) {
            throw new IllegalArgumentException("Recipient email is required for OTP_VERIFICATION template");
        }

        String username = event.userName().trim();

        // Format dynamic HTML body with user and OTP details
        String dynamicHtmlBody = HTML_BODY_TEMPLATE.formatted(
                username,
                event.payload().get("message"),
                event.payload().get("ttlMinutes")
        );

        // Dispatch email using the cached master prototype header and footer
        emailChannelService.sendEmailWithPrototypeHeaderFooter(
                event.recipient().trim(),
                SUBJECT,
                dynamicHtmlBody
        );
    }
}