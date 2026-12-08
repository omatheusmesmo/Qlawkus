package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;

class CrewActivityTest {

    @TempDir
    Path state;

    @Test
    void concludedCrewRecordsActivityWithCrewIdAndConversationPrefix() throws InterruptedException {
        List<ActivityEntry> recorded = new CopyOnWriteArrayList<>();
        CountDownLatch finishedNotice = new CountDownLatch(1);
        ActivityLog activityLog = new ActivityLog() {
            @Override
            public void record(ActivityEntry entry) {
                recorded.add(entry);
            }

            @Override
            public List<ActivityEntry> recent(ActivityQuery query) {
                return List.copyOf(recorded);
            }
        };
        SpecialistsConfig.CrewSettings settings = new SpecialistsConfig.CrewSettings() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public int maxWorkers() {
                return 4;
            }

            @Override
            public int concurrency() {
                return 2;
            }

            @Override
            public Duration workerTimeout() {
                return Duration.ofMinutes(1);
            }

            @Override
            public int maxResultChars() {
                return 4000;
            }

            @Override
            public int retention() {
                return 20;
            }

            @Override
            public int maxActive() {
                return 1;
            }

            @Override
            public int maxQueued() {
                return 3;
            }

            @Override
            public boolean resumeOnStart() {
                return true;
            }

            @Override
            public SpecialistsConfig.OnFinish onFinish() {
                return SpecialistsConfig.OnFinish.NOTICE;
            }

            @Override
            public Duration replyTimeout() {
                return Duration.ofSeconds(10);
            }

            @Override
            public long maxTokens() {
                return 0;
            }

            @Override
            public long workerMaxTokens() {
                return 0;
            }

            @Override
            public int maxToolCalls() {
                return 30;
            }

            @Override
            public int maxToolResultChars() {
                return 6000;
            }

            @Override
            public int maxDepth() {
                return 3;
            }

            @Override
            public Duration maxDuration() {
                return Duration.ofMinutes(30);
            }

            @Override
            public int contextTokens() {
                return 32_000;
            }

            @Override
            public Duration askTimeout() {
                return Duration.ofMinutes(15);
            }

            @Override
            public int maxQuestions() {
                return 3;
            }
        };
        ScheduledThreadPoolExecutor timers = new ScheduledThreadPoolExecutor(1);
        CrewService service = new CrewService(settings, new CrewStore(state.resolve("crews")),
                (conversation, prompt, origin) -> "worker findings", prompt -> "summary",
                Executors.newVirtualThreadPerTaskExecutor(), notice -> finishedNotice.countDown(), reply -> {
                },
                text -> text, Clock.systemUTC(), 0, timers, AgentMeters.disabled(),
                List.of(SpecialistsConfig.Tier.DEFAULT), CrewTracing.disabled(), activityLog);
        try {
            Crew started = service.start("Private crew title", List.of(new CrewTask("worker", "Private brief")),
                    new CrewOrigin("telegram:42", "telegram", "42"));

            assertTrue(finishedNotice.await(5, TimeUnit.SECONDS));
            assertEquals(1, recorded.size());

            ActivityEntry entry = recorded.getFirst();
            assertEquals(ActivityKind.CREW, entry.kind());
            assertEquals(started.id(), entry.name());
            assertEquals("done", entry.outcome());
            assertEquals("telegram", entry.destination());
            assertEquals(ConversationId.CREW_PREFIX + started.id(), entry.conversationId());
            assertFalse(entry.name().contains("Private"));
        } finally {
            service.stop();
        }
    }
}
