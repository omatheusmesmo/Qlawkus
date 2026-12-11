package dev.omatheusmesmo.qlawkus.messaging;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * What a messaging adapter does today, declared once so the orchestrator and the session commands never
 * branch on a provider name. An adapter declares only what its client really implements; a feature the
 * platform has but the adapter does not use yet stays undeclared until the adapter gains it.
 *
 * @param features the {@link Feature features} the adapter implements
 * @param maxMessageLength the longest text the platform accepts in one message, or {@code 0} when the adapter
 *        does not say, in which case {@link ChunkingService} uses its default
 * @param maxInteractiveRows the most option rows one interactive message may carry, or {@code 0} when the
 *        adapter does not cap them (each session may get its own card)
 */
public record ChannelCapabilities(Set<Feature> features, int maxMessageLength, int maxInteractiveRows) {

    /** An adapter that declares nothing. */
    public static final ChannelCapabilities NONE = new ChannelCapabilities(Set.of(), 0, 0);

    /** One thing an adapter can do beyond sending text. */
    public enum Feature {
        /** The adapter starts and reads platform threads inside a chat. */
        NATIVE_THREADS,
        /** The adapter reads and creates forum topics inside a chat. */
        TOPICS,
        /** The adapter sends buttons and turns a press into a typed command. */
        BUTTONS,
        /** The adapter turns a pressed permission control button into the typed permission command. */
        PERMISSION_BUTTONS,
        /** The adapter publishes its commands to the platform's own command menu. */
        COMMAND_MENU,
        /** The adapter edits a message it sent earlier. */
        MESSAGE_EDITING
    }

    public ChannelCapabilities {
        if (maxMessageLength < 0) {
            throw new IllegalArgumentException("maxMessageLength must not be negative");
        }
        if (maxInteractiveRows < 0) {
            throw new IllegalArgumentException("maxInteractiveRows must not be negative");
        }
        EnumSet<Feature> copy = EnumSet.noneOf(Feature.class);
        copy.addAll(features);
        features = Collections.unmodifiableSet(copy);
    }

    public static ChannelCapabilities of(int maxMessageLength, Feature... features) {
        return of(maxMessageLength, 0, features);
    }

    public static ChannelCapabilities of(int maxMessageLength, int maxInteractiveRows, Feature... features) {
        EnumSet<Feature> declared = EnumSet.noneOf(Feature.class);
        Collections.addAll(declared, features);
        return new ChannelCapabilities(declared, maxMessageLength, maxInteractiveRows);
    }

    public boolean supports(Feature feature) {
        return features.contains(feature);
    }
}
