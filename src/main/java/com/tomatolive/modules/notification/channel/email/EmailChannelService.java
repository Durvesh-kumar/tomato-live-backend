package com.tomatolive.modules.notification.channel.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * Core email channel service responsible for assembling and dispatching HTML emails
 * using a cached Prototype template to minimize object allocation overhead.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmailChannelService {

    private final JavaMailSender mailSender;

    /**
     * Global email header shared across all outgoing notification emails.
     */
    /**
     * Global email header shared across all outgoing Tomato Live notification emails.
     */
    private static final String GLOBAL_HEADER =
            "<div style='background: #E23744; background: linear-gradient(135deg, #E23744 0%, #c82333 100%); padding: 24px 20px; text-align: center; font-family: Arial, sans-serif;'>" +
                    "  <h1 style='color: #ffffff; margin: 0; font-size: 24px; font-weight: 700; letter-spacing: 0.5px;'>🍅 Tomato Live</h1>" +
                    "  <p style='color: #ffe4e6; font-size: 12px; margin: 6px 0 0 0;'>Fresh Food, Fast Dispatch &amp; Live Tracking</p>" +
                    "</div>";

    /**
     * Global email footer shared across all outgoing Tomato Live notification emails.
     */
    private static final String GLOBAL_FOOTER =
            "<div style='background: #f8fafc; border-top: 1px solid #e2e8f0; padding: 18px 20px; text-align: center; color: #64748b; font-size: 11px; line-height: 1.6; font-family: Arial, sans-serif;'>" +
                    "  <p style='margin: 0 0 4px 0; color: #475569;'>This is an automated message from <strong>Tomato Live</strong>. Please do not reply directly to this email.</p>" +
                    "  <p style='margin: 0;'>&copy; 2026 Tomato Live. All rights reserved. | Secure Notifications</p>" +
                    "</div>";

    /**
     * Single cached master prototype instance initialized once at class loading time.
     * Prevents repeated object creation and reduces Garbage Collection pressure.
     */
    private static final MasterEmailPrototype MASTER_TEMPLATE = MasterEmailPrototype.builder()
            .headerHtml(GLOBAL_HEADER)
            .footerHtml(GLOBAL_FOOTER)
            .build();

    /**
     * Clones the cached master prototype, injects the dynamic HTML body and subject,
     * and sends the rendered MIME email via JavaMailSender.
     *
     * @param to              recipient email address
     * @param subject         email subject line
     * @param dynamicHtmlBody domain-specific dynamic HTML content
     */
    public void sendEmailWithPrototypeHeaderFooter(
            String to,
            String subject,
            String dynamicHtmlBody) {

        try {
            // Clone the pre-cached master prototype instead of building a new template
            MasterEmailPrototype clonedEmail = MASTER_TEMPLATE.clone();
            clonedEmail.setSubject(subject);
            clonedEmail.setDynamicBody(dynamicHtmlBody);

            // Assemble complete HTML (Header + Dynamic Body + Footer)
            String finalHtmlContent = clonedEmail.assembleFullEmail();

            // Prepare and configure UTF-8 MIME message
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, "UTF-8");

            helper.setTo(to);
            helper.setSubject(clonedEmail.getSubject());
            helper.setText(finalHtmlContent, true);

            // Dispatch email through configured SMTP mail sender
            mailSender.send(mimeMessage);

            log.info("Prototype email successfully dispatched to: {}", to);

        } catch (MessagingException e) {
            log.error("Failed to send prototype email to {}. Error: {}", to, e.getMessage());
            throw new RuntimeException("Email dispatch failed: " + e.getMessage());
        }
    }
}
