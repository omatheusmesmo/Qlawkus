package dev.omatheusmesmo.qlawkus.approval;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Builds an {@link ApprovalService} for tests outside this package. */
public final class ApprovalTestSupport {

    private ApprovalTestSupport() {
    }

    public static ApprovalService service(FileApprovalStore store, Clock clock, List<OwnerAction> ownerActions) {
        return new ApprovalService(store, new TestConfig(), toolName -> Optional.empty(), new SilentNotifier(),
                text -> text, Runnable::run, new AgentDeliveryContext(), new AgentMeters(new SimpleMeterRegistry()),
                clock, ownerActions, tool -> PermissionLevel.ALLOW);
    }

    private record TestConfig() implements ApprovalConfig {
        @Override
        public Duration expiry() {
            return Duration.ofHours(24);
        }

        @Override
        public int maxPending() {
            return 50;
        }

        @Override
        public int previewMaxChars() {
            return 200;
        }

        @Override
        public boolean holdUnseenAddresses() {
            return true;
        }

        @Override
        public Duration grantDuration() {
            return Duration.ofHours(1);
        }

        @Override
        public Duration grantMax() {
            return Duration.ofHours(8);
        }

        @Override
        public Optional<List<String>> tools() {
            return Optional.of(List.of("sendEmail"));
        }
    }

    private static final class SilentNotifier implements ApprovalNotifier {
        @Override
        public void prompt(ApprovalRequest request, MessageCard card) {
        }

        @Override
        public void notifyOrigin(ApprovalRequest request, String message) {
        }

        @Override
        public void decided(ApprovalRequest request) {
        }
    }
}
