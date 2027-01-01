package dev.omatheusmesmo.qlawkus.triggers;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import io.smallrye.config.WithParentName;

/**
 * Named inbound webhook triggers, each key the name in {@code POST /api/triggers/{name}}. The secret of a
 * trigger belongs in the keystore, under the property name of its {@code secret}, and is never written in a
 * file.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.triggers")
public interface TriggersConfig {

    /** The triggers, keyed by name. */
    @WithParentName
    Map<String, NamedTrigger> named();

    interface NamedTrigger {

        /**
         * Instruction the agent runs when this trigger fires. The request body is attached to it as untrusted
         * data.
         */
        String prompt();

        /**
         * Messaging provider whose most recent owner chat receives the reply. When absent, the owner's most
         * recent chat on any provider is used.
         */
        Optional<String> provider();

        /** Shared secret every request is checked against. A trigger without one refuses every call. */
        Optional<String> secret();

        /** {@code bearer} checks {@code Authorization: Bearer}; {@code hmac} checks {@code X-Hub-Signature-256}. */
        @WithDefault("bearer")
        TriggerAuthMode auth();

        /**
         * Longest request body accepted, in bytes. A larger body is refused. A {@code github} trigger always accepts 1 MiB and
         * uses this only to limit the text the model is given.
         */
        @WithDefault("16384")
        @Min(1)
        @Max(1_048_576)
        int maxBodyBytes();

        /** Most requests this trigger accepts in one minute. Further requests are answered 429. */
        @WithDefault("6")
        @Min(1)
        @Max(600)
        int perMinute();

        /** {@code generic} accepts any body; {@code github} verifies {@code X-Hub-Signature-256} and filters GitHub events. */
        @WithDefault("generic")
        TriggerKind kind();

        /** Settings used when {@code kind} is {@code github}. */
        GithubConfig github();
    }

    interface GithubConfig {

        /**
         * Repositories allowed as {@code owner/name}, compared without regard to ASCII case. When absent or empty,
         * every GitHub event is ignored.
         */
        Optional<List<String>> repositories();
    }
}
