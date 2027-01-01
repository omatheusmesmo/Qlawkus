package dev.omatheusmesmo.qlawkus.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

/**
 * The model tiers a chat request may name, as the owner permits them and as this instance can serve
 * them. A pinned tier never switches to another when it fails.
 */
@ApplicationScoped
public class ChatTiers {

    private static final Set<String> KNOWN = Set.of(ServedTier.PRIMARY, ServedTier.SECONDARY, ServedTier.FALLBACK);

    private final ModelFallbackConfig config;

    @Inject
    public ChatTiers(ModelFallbackConfig config) {
        this.config = config;
    }

    /** The permitted tiers this instance can serve, in the order the owner lists them. */
    public List<String> permitted() {
        List<String> names = new ArrayList<>();
        for (String tier : allowed()) {
            if (available(tier)) {
                names.add(tier);
            }
        }
        return List.copyOf(names);
    }

    /**
     * The tier this request pins, or empty when it names none and the default chain answers.
     *
     * @throws ChatTierRejected when the name is unknown, not permitted, or not configured
     */
    public Optional<String> accept(String requested) {
        if (requested == null || requested.isBlank()) {
            return Optional.empty();
        }
        String tier = requested.strip().toLowerCase(Locale.ROOT);
        if (!KNOWN.contains(tier)) {
            throw new ChatTierRejected(Response.Status.BAD_REQUEST,
                    "Unknown model tier: " + requested.strip() + ". Use primary, secondary or fallback.");
        }
        if (!allowed().contains(tier)) {
            throw new ChatTierRejected(Response.Status.FORBIDDEN,
                    "Model tier " + tier + " is not permitted. Permitted tiers: " + String.join(", ", allowed()) + ".");
        }
        if (ServedTier.SECONDARY.equals(tier) && !config.secondaryEnabled()) {
            throw new ChatTierRejected(Response.Status.CONFLICT, "The secondary model tier is not configured.");
        }
        if (ServedTier.FALLBACK.equals(tier) && !config.fallbackEnabled()) {
            throw new ChatTierRejected(Response.Status.CONFLICT, "The fallback model tier is not configured.");
        }
        return Optional.of(tier);
    }

    private List<String> allowed() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (String raw : config.chatTiers()) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String tier = raw.strip().toLowerCase(Locale.ROOT);
            if (KNOWN.contains(tier)) {
                names.add(tier);
            }
        }
        return List.copyOf(names);
    }

    private boolean available(String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> true;
            case ServedTier.SECONDARY -> config.secondaryEnabled();
            case ServedTier.FALLBACK -> config.fallbackEnabled();
            default -> false;
        };
    }
}
