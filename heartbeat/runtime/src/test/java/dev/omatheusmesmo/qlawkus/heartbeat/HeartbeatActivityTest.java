package dev.omatheusmesmo.qlawkus.heartbeat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityQuery;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.task.OwnerNoticeDelivery;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.json.JsonMapper;

class HeartbeatActivityTest {

    @TempDir
    Path directory;

    @Test
    void completedHeartbeatBeatRecordsActivityWithoutPromptOrAlertText() {
        List<ActivityEntry> recorded = new ArrayList<>();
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
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T10:00:00Z"));
        OwnerChatDirectory chats = new OwnerChatDirectory() {
            private final OwnerChat chat = new OwnerChat("telegram", "42", Instant.EPOCH);

            @Override
            public void remember(String provider, String chatId) {
            }

            @Override
            public Optional<OwnerChat> lastChat(String provider) {
                return "telegram".equals(provider) ? Optional.of(chat) : Optional.empty();
            }

            @Override
            public Optional<OwnerChat> mostRecent() {
                return Optional.of(chat);
            }
        };
        OwnerNoticeDelivery delivery = new OwnerNoticeDelivery() {
            @Override
            public boolean isAvailable(String provider) {
                return "telegram".equals(provider);
            }

            @Override
            public void send(MessageOrigin origin, TaskDestination destination, MessageCard notice, Duration remaining) {
            }
        };
        HeartbeatConfig config = new HeartbeatConfig() {
            @Override
            public int minimumIntervalMinutes() {
                return 1;
            }

            @Override
            public int deadlineSeconds() {
                return 15;
            }

            @Override
            public int ackMaxChars() {
                return 300;
            }

            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public int intervalMinutes() {
                return 30;
            }

            @Override
            public Optional<String> prompt() {
                return Optional.empty();
            }

            @Override
            public Optional<String> provider() {
                return Optional.empty();
            }

            @Override
            public int maximumDailyRuns() {
                return 24;
            }

            @Override
            public HeartbeatUnattended unattended() {
                return HeartbeatUnattended.MATRIX;
            }
        };
        HeartbeatStateFile state = new HeartbeatStateFile(directory.resolve("heartbeat.json"),
                JsonMapper.builder().build());
        HeartbeatService service = new HeartbeatService(config, state, chats, () -> delivery,
                () -> new HeartbeatObservations(1, 0, true),
                (prompt, destination) -> "Disk space low on rootfs",
                clock, Runnable::run, new AgentMeters(new SimpleMeterRegistry()), ignored -> {
                }, activityLog, (due, beat) -> {
                }, AutonomyGate.OPEN);

        service.configure(new HeartbeatSettings(true, 1, "Sensitive checklist prompt", "telegram"));
        clock.advance(Duration.ofMinutes(1));
        service.tick();

        assertEquals(1, recorded.size());
        ActivityEntry entry = recorded.getFirst();
        assertEquals(ActivityKind.HEARTBEAT, entry.kind());
        assertEquals("heartbeat", entry.name());
        assertEquals("notified", entry.outcome());
        assertEquals("telegram", entry.destination());
        assertEquals(ConversationId.HEARTBEAT, entry.conversationId());
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration delta) {
            now = now.plus(delta);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
