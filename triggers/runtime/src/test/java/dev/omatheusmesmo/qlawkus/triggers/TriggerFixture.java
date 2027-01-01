package dev.omatheusmesmo.qlawkus.triggers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.triggers.TriggersConfig.GithubConfig;
import dev.omatheusmesmo.qlawkus.triggers.TriggersConfig.NamedTrigger;

/** One trigger and one set of owner chats, for the tests of the ingress. */
final class TriggerFixture {

    static final String NAME = "github-deploy";
    static final String SECRET = "example-trigger-secret";
    static final String PROMPT = "Summarize the event.";
    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private TriggerFixture() {
    }

    /** A bearer trigger that delivers to the owner's Telegram chat. */
    static NamedTrigger trigger(String secret, int maxBodyBytes, int perMinute) {
        return new Named(PROMPT, Optional.of("telegram"), Optional.ofNullable(secret), TriggerAuthMode.BEARER, maxBodyBytes,
                perMinute);
    }

    static TriggersConfig config(NamedTrigger trigger) {
        return () -> Map.of(NAME, trigger);
    }

    /** An ingress with one trigger, a clock that stands still and a turn that runs on the calling thread. */
    static TriggerIngress ingress(NamedTrigger trigger, AutonomyGate gate, TriggerTurn turn) {
        return ingress(trigger, gate, new Owners("telegram", Set.of("telegram")), turn);
    }

    static TriggerIngress ingress(NamedTrigger trigger, AutonomyGate gate, OwnerChatDirectory owners, TriggerTurn turn) {
        return new TriggerIngress(config(trigger), gate, owners, turn, Clock.fixed(NOW, ZoneOffset.UTC), Runnable::run);
    }

    /** Owner chats: one on each provider of {@code providers}, the most recent on {@code mostRecent}. */
    static final class Owners implements OwnerChatDirectory {

        private final String mostRecent;
        private final Set<String> providers;

        Owners(String mostRecent, Set<String> providers) {
            this.mostRecent = mostRecent;
            this.providers = providers;
        }

        @Override
        public void remember(String providerId, String chatId) {
        }

        @Override
        public Optional<OwnerChat> lastChat(String providerId) {
            return providerId != null && providers.contains(providerId)
                    ? Optional.of(new OwnerChat(providerId, "chat-1", NOW))
                    : Optional.empty();
        }

        @Override
        public Optional<OwnerChat> mostRecent() {
            return lastChat(mostRecent);
        }
    }

    record Named(String prompt, Optional<String> provider, Optional<String> secret, TriggerAuthMode auth, int maxBodyBytes,
            int perMinute, TriggerKind kind, GithubConfig github) implements NamedTrigger {

        Named(String prompt, Optional<String> provider, Optional<String> secret, TriggerAuthMode auth, int maxBodyBytes,
                int perMinute) {
            this(prompt, provider, secret, auth, maxBodyBytes, perMinute, TriggerKind.GENERIC, Optional::empty);
        }

        static Named github(String secret, TriggerAuthMode auth, List<String> repositories, int perMinute) {
            return new Named(PROMPT, Optional.of("telegram"), Optional.ofNullable(secret), auth, 16384, perMinute,
                    TriggerKind.GITHUB, () -> Optional.ofNullable(repositories));
        }
    }
}
