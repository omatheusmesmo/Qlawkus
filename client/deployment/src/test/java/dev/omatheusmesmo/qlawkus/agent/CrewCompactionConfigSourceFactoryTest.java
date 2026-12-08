package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Iterator;
import java.util.List;

import org.eclipse.microprofile.config.spi.ConfigSource;
import org.junit.jupiter.api.Test;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigValue;

class CrewCompactionConfigSourceFactoryTest {

    @Test
    void defaultsCrewContextWindowTo32000WhenUnsetOrAtDefaultOrdinal() {
        CrewCompactionConfigSourceFactory factory = new CrewCompactionConfigSourceFactory();
        ConfigSource source = singleSource(factory.getConfigSources(new StubContext(null)));
        assertEquals("32000", source.getValue(CrewCompactionConfigSourceFactory.CREW_CONTEXT_WINDOW_KEY));

        ConfigValue defaultOrdinalValue = ConfigValue.builder()
                .withName(CrewCompactionConfigSourceFactory.CONTEXT_TOKENS_KEY)
                .withValue("16000")
                .withConfigSourceOrdinal(0)
                .build();
        ConfigSource lowOrdinalSource = singleSource(factory.getConfigSources(new StubContext(defaultOrdinalValue)));
        assertEquals("32000",
                lowOrdinalSource.getValue(CrewCompactionConfigSourceFactory.CREW_CONTEXT_WINDOW_KEY));
    }

    @Test
    void forwardsExplicitCrewContextTokensToCompactionProfileBudget() {
        CrewCompactionConfigSourceFactory factory = new CrewCompactionConfigSourceFactory();
        ConfigValue override = ConfigValue.builder()
                .withName(CrewCompactionConfigSourceFactory.CONTEXT_TOKENS_KEY)
                .withValue("65536")
                .withConfigSourceOrdinal(250)
                .build();
        ConfigSource source = singleSource(factory.getConfigSources(new StubContext(override)));
        assertEquals("65536", source.getValue(CrewCompactionConfigSourceFactory.CREW_CONTEXT_WINDOW_KEY));
    }

    private static ConfigSource singleSource(Iterable<ConfigSource> sources) {
        Iterator<ConfigSource> it = sources.iterator();
        return it.next();
    }

    private static final class StubContext implements ConfigSourceContext {

        private final ConfigValue value;

        StubContext(ConfigValue value) {
            this.value = value;
        }

        @Override
        public ConfigValue getValue(String name) {
            if (CrewCompactionConfigSourceFactory.CONTEXT_TOKENS_KEY.equals(name)) {
                return value;
            }
            return null;
        }

        @Override
        public List<String> getProfiles() {
            return List.of();
        }

        @Override
        public Iterator<String> iterateNames() {
            return List.<String> of().iterator();
        }
    }
}
