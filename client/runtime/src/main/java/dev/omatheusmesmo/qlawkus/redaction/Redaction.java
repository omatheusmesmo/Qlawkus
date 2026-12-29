package dev.omatheusmesmo.qlawkus.redaction;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.BinaryOperator;
import java.util.function.Function;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.request.ChatRequest;
import dev.omatheusmesmo.qlawkus.config.RedactionConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.runtime.StartupEvent;

/**
 * What is hidden from the model providers, read once from {@link RedactionConfig}.
 *
 * <p>
 * A placeholder carries a tag computed from the value with a key that lives as long as the process. The same value gets
 * the same placeholder in every request, which keeps the prompt cache of the provider useful, and the provider cannot
 * test a guess against it, as it could with a plain hash of a card number.
 */
@ApplicationScoped
public class Redaction {

    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ0123456789";
    private static final int TAG_LENGTH = 8;
    private static final String HMAC = "HmacSHA256";

    private final boolean enabled;
    private final boolean restoreInReplies;
    private final Duration budget;
    private final List<Detector> detectors;
    private final SecretKeySpec key;
    private final AgentMeters meters;

    @Inject
    public Redaction(RedactionConfig config, AgentMeters meters) {
        this(config.enabled(), config.enabled() ? detectors(config) : List.of(), config.budget(),
                config.restoreInReplies(), meters);
    }

    Redaction(boolean enabled, List<Detector> detectors, Duration budget, boolean restoreInReplies, AgentMeters meters) {
        this.enabled = enabled;
        this.detectors = detectors;
        this.budget = budget;
        this.restoreInReplies = restoreInReplies;
        this.meters = meters;
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        this.key = new SecretKeySpec(random, HMAC);
    }

    /** Sends everything as it is. */
    public static Redaction disabled() {
        return new Redaction(false, List.of(), Duration.ofSeconds(1), true, AgentMeters.disabled());
    }

    /** Builds the detectors at start, so a pattern that cannot be used stops the boot and not the first message. */
    void validate(@Observes StartupEvent event) {
        if (enabled && detectors.isEmpty()) {
            throw new IllegalStateException(
                    "qlawkus.redaction.enabled is on, but no detector is chosen and no pattern is set");
        }
    }

    public boolean enabled() {
        return enabled;
    }

    /** A request of a conversation. Each value has its own placeholder, so the model can tell them apart. */
    HiddenRequest hide(ChatRequest request) {
        return hiding((detector, value) -> "[" + detector + "_" + tag(value) + "]",
                session -> HiddenRequest.of(request, session, restoreInReplies));
    }

    /**
     * Text that is embedded, classified or spoken, whose answer does not repeat it. The placeholder names the kind of
     * value alone, because a tag changes at each start and would make the vector of the same text change with it.
     */
    public String hide(String text) {
        return hide(Collections.singletonList(text)).getFirst();
    }

    /** The texts of one request, in the same order. */
    public List<String> hide(List<String> texts) {
        return enabled
                ? hiding((detector, value) -> "[" + detector + "]", session -> texts.stream().map(session::redact).toList())
                : texts;
    }

    private <T> T hiding(BinaryOperator<String> placeholder, Function<RedactionSession, T> work) {
        RedactionSession session = new RedactionSession(detectors, budget, placeholder);
        T hidden;
        try {
            hidden = work.apply(session);
        } catch (RedactionFailedException explained) {
            throw explained;
        } catch (RedactionTimeoutException timeout) {
            throw new RedactionFailedException(timeout.getMessage(), timeout);
        } catch (RuntimeException unexpected) {
            throw new RedactionFailedException(unexpected.getClass().getSimpleName(), null);
        }
        session.replaced().forEach(meters::redacted);
        return hidden;
    }

    private String tag(String value) {
        byte[] digest;
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            digest = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        StringBuilder tag = new StringBuilder(TAG_LENGTH);
        for (int i = 0; i < TAG_LENGTH; i++) {
            tag.append(ALPHABET.charAt(digest[i] & 31));
        }
        return tag.toString();
    }

    private static List<Detector> detectors(RedactionConfig config) {
        List<Detector> chosen = new ArrayList<>();
        for (RedactionConfig.BuiltIn builtIn : config.detectors()) {
            chosen.add(switch (builtIn) {
                case CARD -> Detectors.CARD;
                case TOKEN -> Detectors.TOKEN;
                case EMAIL -> Detectors.EMAIL;
                case PHONE -> Detectors.PHONE;
            });
        }
        Set<String> reserved = Set.of("CARD", "TOKEN", "EMAIL", "PHONE");
        config.patterns().forEach((name, regex) -> {
            if (reserved.contains(name)) {
                throw new IllegalArgumentException(
                        "qlawkus.redaction.patterns: " + name + " is the name of a built-in detector");
            }
            chosen.add(custom(name, regex));
        });
        return List.copyOf(chosen);
    }

    private static Detector custom(String name, String regex) {
        try {
            return Detectors.custom(name, regex);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(
                    "qlawkus.redaction.patterns.\"" + name + "\" cannot be used: " + invalid.getMessage(), invalid);
        }
    }
}
