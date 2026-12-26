package com.tomatolive.common.util;

import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.repository.AuthRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.regex.Pattern;

@Component
public class NormalizedIdentifierHelper {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern INDIAN_PHONE_PATTERN =
            Pattern.compile("^[6-9]\\d{9}$");

    private final AuthRepository repository;

    public NormalizedIdentifierHelper(AuthRepository repository) {

        this.repository = repository;
    }

    public record LookupContext(
            String normalizedIdentifier,
            String identifierType,
            Optional<User> existingUser
    ) {}

    @Transactional
    public LookupContext validateAndLookup(String rawIdentifier) {
        if (rawIdentifier == null || rawIdentifier.isBlank()) {
            throw new IllegalArgumentException("Identifier is required.");
        }

        String trimmed = rawIdentifier.trim();
        String type = getIdentifierType(trimmed);

        if ("EMAIL".equalsIgnoreCase(type)) {
            String email = trimmed.toLowerCase();
            if (!EMAIL_PATTERN.matcher(email).matches()) {
                throw new BadRequestException("Invalid email format.");
            }
            return new LookupContext(email, "EMAIL", repository.findByEmail(email));
        }

        String phone = normalizeIndianPhone(trimmed);
        if (!INDIAN_PHONE_PATTERN.matcher(phone).matches()) {
            throw new BadRequestException("Invalid Indian phone number.");
        }
        return new LookupContext(phone, "PHONE", repository.findByPhone(phone));
    }

    private String normalizeIndianPhone(String rawPhone) {
        String clean = rawPhone.replaceAll("[\\s-]", "");
        if (clean.startsWith("+91") && clean.length() == 13) {
            return clean.substring(3);
        }
        if (clean.startsWith("91") && clean.length() == 12) {
            return clean.substring(2);
        }
        if (clean.startsWith("0") && clean.length() == 11) {
            return clean.substring(1);
        }
        return clean;
    }

    /**
     * Identifies whether the given input string is an EMAIL or a PHONE number.
     * Returns "EMAIL" or "PHONE" as a String.
     */
    private static String getIdentifierType(String identifier) {
        if (identifier == null || identifier.trim().isEmpty()) {
            throw new BadRequestException("Identifier cannot be null or empty!");
        }

        // Check if it contains '@' to determine if it's an email
        if (identifier.contains("@")) {
            return "email";
        } else {
            // Basic validation can be added here if needed for phone numbers
            return "phone";
        }
    }
}