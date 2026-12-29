package dev.omatheusmesmo.qlawkus.messaging.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.spi.Converter;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import io.smallrye.config.Converters;

@ApplicationScoped
public class MessagingAuthService {

    private final MessagingAuthConfig config;

    public static final String WILDCARD = "*";
    private static final Converter<List<String>> IDS = Converters.newCollectionConverter(value -> value, ArrayList::new);

    @Inject
    public MessagingAuthService(MessagingAuthConfig config) {
        this.config = config;
    }

    public boolean isAuthorized(MessagingMessage message) {
        List<String> allowed = listedIds(config.allowedUsers(), message.providerId());
        if (allowed.contains(WILDCARD)) {
            return true;
        }
        return message.userId() != null && allowed.contains(message.userId());
    }

    /**
     * Whether the sender is known to be someone other than the owner: the list names people and also holds
     * {@code *}, and it was the wildcard that let this sender in. A list with only {@code *} names nobody, so it
     * cannot tell.
     */
    public boolean isGuest(MessagingMessage message) {
        List<String> allowed = listedIds(config.allowedUsers(), message.providerId());
        return allowed.contains(WILDCARD) && allowed.stream().anyMatch(id -> !WILDCARD.equals(id))
                && (message.userId() == null || !allowed.contains(message.userId()));
    }

    /**
     * Whether the sender may use commands and press buttons. Someone only the wildcard lets in may talk to the agent
     * and nothing else.
     */
    public boolean mayCommand(MessagingMessage message) {
        return isAuthorized(message) && !isGuest(message);
    }

    static List<String> listedIds(Map<String, Optional<String>> allowedUsers, String providerId) {
        if (allowedUsers == null) {
            return List.of();
        }
        String raw = allowedUsers.getOrDefault(providerId, Optional.empty()).orElse("");
        List<String> ids = IDS.convert(raw);
        return (ids == null ? List.<String> of() : ids).stream()
                .filter(id -> id != null && !id.isBlank())
                .toList();
    }
}
