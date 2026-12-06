package dev.omatheusmesmo.qlawkus.agent;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.PropertiesConfigSource;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * Maps {@code qlawkus.specialists.crew.context-tokens} (default {@code 32000}) onto the {@code crew}
 * compaction profile's {@code budget.context-window} at a low ordinal so explicit upstream overrides
 * still win while keeping {@code client} free of any compile dependency on {@code specialists}.
 */
public final class CrewCompactionConfigSourceFactory implements ConfigSourceFactory {

    public static final String CONTEXT_TOKENS_KEY = "qlawkus.specialists.crew.context-tokens";
    public static final String CREW_CONTEXT_WINDOW_KEY =
            "quarkus.langchain4j.compaction.profiles.\"crew\".budget.context-window";
    public static final String DEFAULT_CONTEXT_TOKENS = "32000";

    private static final String NAME = "QlawkusCrewCompactionConfig";
    private static final int ORDINAL = 90;

    @Override
    public Iterable<ConfigSource> getConfigSources(ConfigSourceContext context) {
        String tokens = DEFAULT_CONTEXT_TOKENS;
        ConfigValue configured = context.getValue(CONTEXT_TOKENS_KEY);
        if (configured != null && configured.getValue() != null && !configured.getValue().isBlank()
                && configured.getConfigSourceOrdinal() > ORDINAL) {
            tokens = configured.getValue().trim();
        }
        return List.of(new PropertiesConfigSource(Map.of(CREW_CONTEXT_WINDOW_KEY, tokens), NAME, ORDINAL));
    }

    @Override
    public OptionalInt getPriority() {
        return OptionalInt.of(ORDINAL);
    }
}
