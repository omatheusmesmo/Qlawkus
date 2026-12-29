package dev.omatheusmesmo.qlawkus.langfuse;

import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigDocIgnore;
import io.quarkus.runtime.annotations.ConfigGroup;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;

/**
 * The names the export settings had up to 0.11.3. Nothing reads this mapping: the defaults of
 * {@code quarkus.ai-telemetry.langfuse} take their value from these names. Declaring them makes Quarkus report an
 * instance that still uses them as deprecated, where it would otherwise say that they are ignored.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "quarkus.langfuse")
public interface EarlierLangfuseConfig {

    /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.base-url}. */
    @ConfigDocIgnore
    @Deprecated(since = "0.12.0")
    Optional<String> baseUrl();

    /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.public-key}. */
    @ConfigDocIgnore
    @Deprecated(since = "0.12.0")
    Optional<String> publicKey();

    /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.secret-key}. */
    @ConfigDocIgnore
    @Deprecated(since = "0.12.0")
    Optional<String> secretKey();

    /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.environment}. */
    @ConfigDocIgnore
    @Deprecated(since = "0.12.0")
    Optional<String> environment();

    /** Settings of the exporter. */
    @ConfigDocIgnore
    Otel otel();

    /** Settings of the exporter. */
    @ConfigGroup
    interface Otel {

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.trace-ingestion-path}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> traceIngestionPath();

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.span-filter}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> spanFilter();

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.tls-configuration-name}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> tlsConfigurationName();

        /** Settings of the proxy in front of Langfuse. */
        @ConfigDocIgnore
        ProxyOptions proxyOptions();
    }

    /** Settings of the proxy in front of Langfuse. */
    @ConfigGroup
    interface ProxyOptions {

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.proxy-options.enabled}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> enabled();

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.proxy-options.host}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> host();

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.proxy-options.port}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> port();

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.proxy-options.username}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> username();

        /** @deprecated Use {@code quarkus.ai-telemetry.langfuse.otel.proxy-options.password}. */
        @ConfigDocIgnore
        @Deprecated(since = "0.12.0")
        Optional<String> password();
    }
}
