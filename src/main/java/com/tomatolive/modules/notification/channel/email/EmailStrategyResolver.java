package com.tomatolive.modules.notification.channel.email;


import java.util.List;

import com.tomatolive.common.dto.NotificationEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Resolves and executes the appropriate {@link EmailStrategy} based on the
 * incoming notification event's template name.
 */
@Component
@RequiredArgsConstructor
public class EmailStrategyResolver {

    /**
     * Spring-injected list of all registered AuthEmailStrategy implementations.
     */
    private final List<EmailStrategy> strategies;

    /**
     * Validates mandatory user context, selects the matching email strategy,
     * and triggers email delivery.
     *
     * @param event incoming notification event payload
     * @throws IllegalArgumentException if username is missing or no matching strategy is found
     */
    public void resolveAndSend(NotificationEvent event) {
        if (event == null || event.userName() == null || event.userName().isBlank()) {
            throw new IllegalArgumentException("User / username is missing in notification event");
        }

        // Find the first strategy supporting this event's template; fail fast if unsupported
        EmailStrategy matchedStrategy = strategies.stream()
                .filter(strategy -> strategy.supports(event))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unsupported auth email template: " + event.templateName()
                ));

        matchedStrategy.send(event);
    }
}
