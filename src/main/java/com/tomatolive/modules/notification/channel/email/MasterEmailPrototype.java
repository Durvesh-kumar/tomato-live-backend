package com.tomatolive.modules.notification.channel.email;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MasterEmailPrototype implements Cloneable {

    // Common email header containing logo and branding
    private String headerHtml;

    // Common email footer containing copyright and useful links
    private String footerHtml;

    // Dynamic content that varies per email (OTP, invitation, order alert, etc.)
    private String dynamicBody;

    // Email subject line
    private String subject;

    /**
     * Creates a copy of the master email template.
     *
     * Implements the Prototype Design Pattern to reuse
     * common email structures such as headers and footers
     * without rebuilding them for every email.
     *
     * @return a cloned instance of MasterEmailPrototype
     */
    @Override
    public MasterEmailPrototype clone() {
        try {
            return (MasterEmailPrototype) super.clone();
        } catch (CloneNotSupportedException e) {
            log.error("Failed to clone MasterEmailPrototype", e);
            throw new RuntimeException("Email template cloning failed: " + e.getMessage());
        }
    }

    /**
     * Builds the final email HTML by combining:
     * 1. Fixed header section
     * 2. Dynamic email content
     * 3. Fixed footer section
     *
     * @return complete HTML email content
     */
    public String assembleFullEmail() {
        return "<div style='background-color: #f3f4f6; padding: 30px 0; font-family: Arial, sans-serif;'>" +
                "  <div style='max-width: 600px; margin: 0 auto; background: #ffffff; border-radius: 8px; overflow: hidden; box-shadow: 0 4px 10px rgba(0,0,0,0.05);'>" +

                // Fixed header section
                headerHtml +

                // Dynamic email content section
                "<div style='padding: 30px;'>" + dynamicBody + "</div>" +

                // Fixed footer section
                footerHtml +

                "  </div>" +
                "</div>";
    }
}