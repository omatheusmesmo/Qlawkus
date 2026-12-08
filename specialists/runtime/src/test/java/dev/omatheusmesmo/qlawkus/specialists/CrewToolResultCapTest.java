package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.smallrye.config.WithDefault;

class CrewToolResultCapTest {

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void defaultConfigCapIs6000Chars() throws NoSuchMethodException {
        String configuredDefault = SpecialistsConfig.CrewSettings.class.getMethod("maxToolResultChars")
                .getAnnotation(WithDefault.class).value();
        assertEquals("6000", configuredDefault);
    }

    @Test
    void capsCrewWorkerByConversationIdAndWorkload() {
        CrewToolResultCap cap = capWithLimit(6000);

        delivery.set(ConversationId.crew("0123456789abcdef", "research"), "telegram", "42", true);
        assertEquals(6000, cap.cap(20_000));
        assertEquals(4000, cap.cap(4000));

        delivery.clear();
        assertEquals(20_000, WorkloadContext.callAs(WorkloadContext.INTERACTIVE, () -> cap.cap(20_000)));
        assertEquals(20_000, WorkloadContext.callAs(WorkloadContext.BATCH, () -> cap.cap(20_000)));
        assertEquals(6000, WorkloadContext.callAs(WorkloadContext.CREW, () -> cap.cap(20_000)));
    }

    @Test
    void leavesOwnerTurnsUntouchedAndClampsCrewCapToAtLeast512() {
        CrewToolResultCap lowCap = capWithLimit(128);

        delivery.set("telegram:42", "telegram", "42");
        assertEquals(20_000, lowCap.cap(20_000));

        delivery.set(ConversationId.SHARED, null, null);
        assertEquals(8000, lowCap.cap(8000));

        delivery.set(ConversationId.crew("0123456789abcdef", "research"), "telegram", "42", true);
        assertEquals(512, lowCap.cap(20_000));
    }

    private CrewToolResultCap capWithLimit(int maxToolResultChars) {
        SpecialistsConfig.CrewSettings base = CrewFixtures.settings(true, 4, 2, Duration.ofMinutes(1),
                4000, 20);
        SpecialistsConfig.CrewSettings crewSettings = new SpecialistsConfig.CrewSettings() {
            @Override
            public boolean enabled() {
                return base.enabled();
            }

            @Override
            public int maxWorkers() {
                return base.maxWorkers();
            }

            @Override
            public int maxActive() {
                return base.maxActive();
            }

            @Override
            public int maxQueued() {
                return base.maxQueued();
            }

            @Override
            public int concurrency() {
                return base.concurrency();
            }

            @Override
            public boolean resumeOnStart() {
                return base.resumeOnStart();
            }

            @Override
            public Duration workerTimeout() {
                return base.workerTimeout();
            }

            @Override
            public int maxResultChars() {
                return base.maxResultChars();
            }

            @Override
            public int retention() {
                return base.retention();
            }

            @Override
            public long maxTokens() {
                return base.maxTokens();
            }

            @Override
            public long workerMaxTokens() {
                return base.workerMaxTokens();
            }

            @Override
            public int maxToolCalls() {
                return base.maxToolCalls();
            }

            @Override
            public int maxToolResultChars() {
                return maxToolResultChars;
            }

            @Override
            public SpecialistsConfig.OnFinish onFinish() {
                return base.onFinish();
            }

            @Override
            public Duration replyTimeout() {
                return base.replyTimeout();
            }

            @Override
            public int maxDepth() {
                return base.maxDepth();
            }

            @Override
            public Duration maxDuration() {
                return base.maxDuration();
            }

            @Override
            public int contextTokens() {
                return base.contextTokens();
            }

            @Override
            public Duration askTimeout() {
                return base.askTimeout();
            }

            @Override
            public int maxQuestions() {
                return base.maxQuestions();
            }
        };
        SpecialistsConfig config = new SpecialistsConfig() {
            @Override
            public List<Tier> allowedModels() {
                return List.of(Tier.DEFAULT, Tier.FALLBACK);
            }

            @Override
            public int timeoutSeconds() {
                return 45;
            }

            @Override
            public int maxOutputTokens() {
                return 256;
            }

            @Override
            public CrewSettings crew() {
                return crewSettings;
            }
        };
        return new CrewToolResultCap(config, delivery);
    }
}
