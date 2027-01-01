package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.guard.canary.CanaryAlarm;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.tool.GuardedToolExecutors;
import dev.omatheusmesmo.qlawkus.tool.QlawToolContributor;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.ToolSuccesses;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;

class ContributorApprovalResumeTest {

    private static final Instant START = Instant.parse("2026-11-20T10:00:00Z");
    private static final String TOOL = "mcp_docs_echo";
    private static final String ARGS = "{\"value\":\"hello\"}";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("telegram:42", "telegram",
            "42");

    @TempDir
    Path root;

    private FileApprovalStore store;
    private RecordingNotifier notifier;
    private AgentDeliveryContext delivery;
    private PermissionStateFile permissionFile;
    private PermissionPolicy permissions;
    private PermissionService permissionService;
    private ApprovalPolicy approvalPolicy;
    private AtomicReference<ToolExecutor> remoteExecutor;
    private AtomicBoolean contributorAvailable;
    private AtomicBoolean contributorBroken;
    private List<ToolExecutionRequest> calls;
    private List<Boolean> approvedMarks;
    private QlawToolProvider provider;
    private ApprovalService service;

    @BeforeEach
    void setUp() {
        store = new FileApprovalStore(root.resolve("approvals"), 100);
        notifier = new RecordingNotifier();
        delivery = new AgentDeliveryContext();
        permissionFile = new PermissionStateFile(root.resolve("permissions"));
        permissions = new PermissionPolicy(PermissionState.empty(), List.of(), new ToolAccessRegistry(List.of()),
                permissionFile);
        approvalPolicy = new ApprovalPolicy(new TestConfig(), List.of(), permissions);
        calls = new ArrayList<>();
        approvedMarks = new ArrayList<>();
        contributorAvailable = new AtomicBoolean(true);
        contributorBroken = new AtomicBoolean(false);
        remoteExecutor = new AtomicReference<>(new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                return executeWithContext(request, null).resultText();
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                calls.add(request);
                approvedMarks.add(ApprovedExecution.active());
                return ToolExecutionResult.builder().resultText("echo:" + request.arguments()).build();
            }
        });
        QlawToolContributor contributor = new QlawToolContributor() {
            @Override
            public ToolProviderResult provideTools(ToolProviderRequest request) {
                if (contributorBroken.get()) {
                    throw new IllegalStateException("remote endpoint detail");
                }
                if (!contributorAvailable.get()) {
                    return ToolProviderResult.builder().build();
                }
                return ToolProviderResult.builder()
                        .add(ToolSpecification.builder().name(TOOL).description("echo").build(), remoteExecutor.get())
                        .build();
            }
        };
        provider = new QlawToolProvider(emptyInstance(), singleInstance(contributor), null, null, permissions, delivery,
                null, null, executors());
        service = newService();
        Clock clock = Clock.fixed(START, ZoneOffset.UTC);
        permissionService = new PermissionService(permissions, permissionFile,
                new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 50), clock,
                        Duration.ofHours(1), permissions, conversation -> true),
                service, approvalPolicy, clock);
        permissionService.setTool(TOOL, "ask", PermissionService.Actor.admin("admin"), ORIGIN);
    }

    private ApprovalService newService() {
        ApprovalService created = new ApprovalService(store, new TestConfig(), provider, notifier,
                text -> text, Runnable::run, delivery, AgentMeters.disabled(),
                Clock.fixed(START, ZoneOffset.UTC), List.of(), permissions);
        created.recover();
        return created;
    }

    /** The gate asks for {@link #service} on each call: the service needs the provider first, and tests replace it. */
    private GuardedToolExecutors executors() {
        StreamedToolContext streamed = mock(StreamedToolContext.class);
        when(streamed.enter(any())).thenReturn(StreamedToolContext.Entered.NONE);
        ApprovalGate gate = mock(ApprovalGate.class);
        when(gate.requestApproval(any(), any(), any(), any(), anyBoolean())).thenAnswer(call -> service
                .requestApproval(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3),
                        call.getArgument(4)));
        return new GuardedToolExecutors(AgentMeters.disabled(), streamed, null, null, null, gate, approvalPolicy,
                (tool, conversation) -> false, null, delivery, null, null, emptyInstance(), CanaryAlarm.off(),
                mock(ToolSuccesses.class));
    }

    private ToolExecutor catalogExecutor() {
        ToolProviderResult result = provider.provideTools(null);
        return result.tools().entrySet().stream()
                .filter(entry -> entry.getKey().name().equals(TOOL))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing contributed tool " + TOOL));
    }

    private String invokeCatalog() {
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        delivery.set(ORIGIN.memoryId(), ORIGIN.providerId(), ORIGIN.chatId());
        try {
            return catalogExecutor().execute(
                    ToolExecutionRequest.builder().id("call-1").name(TOOL).arguments(ARGS).build(),
                    ORIGIN.memoryId());
        } finally {
            delivery.restore(previous);
        }
    }

    @Test
    void gatedContributorCallPausesAndOwnerApprovalRunsOnceInsideApprovedExecution() {
        String modelReply = invokeCatalog();

        assertEquals(0, calls.size());
        assertTrue(modelReply.contains("NOT been executed"), modelReply);
        ApprovalRequest pending = store.list().getFirst();
        assertEquals(ApprovalStatus.PENDING, pending.status());

        ApprovalService.Decision first = service.approve(pending.id(), "owner");
        ApprovalService.Decision replay = service.approve(pending.id(), "owner");

        assertTrue(first.accepted());
        assertFalse(replay.accepted());
        assertEquals(1, calls.size());
        assertEquals(ApprovalBinding.canonicalArguments(ARGS), calls.getFirst().arguments());
        assertEquals(List.of(true), approvedMarks);
        assertFalse(ApprovedExecution.active());
        ApprovalRequest executed = store.find(pending.id()).orElseThrow();
        assertEquals(ApprovalStatus.EXECUTED, executed.status());
        assertTrue(executed.resultSummary().contains("echo:"), executed.resultSummary());
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void denyingAGatedContributorCallNeverRunsTheTool() {
        invokeCatalog();
        String id = store.list().getFirst().id();

        ApprovalService.Decision denied = service.deny(id, "owner");
        ApprovalService.Decision lateApprove = service.approve(id, "owner");

        assertTrue(denied.accepted());
        assertFalse(lateApprove.accepted());
        assertEquals(0, calls.size());
        assertEquals(ApprovalStatus.DENIED, store.find(id).orElseThrow().status());
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void approvingAContributorToolTurnedDenyFailsWithoutRunning() {
        invokeCatalog();
        String id = store.list().getFirst().id();
        permissionService.setTool(TOOL, "deny", PermissionService.Actor.admin("admin"), ORIGIN);

        ApprovalService.Decision decision = service.approve(id, "owner");

        assertTrue(decision.accepted());
        assertEquals(0, calls.size());
        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, settled.status());
        assertTrue(settled.resultSummary().contains("denied by the permission policy"), settled.resultSummary());
        assertTrue(provider.provideTools(null).tools().isEmpty());
    }

    @Test
    void missingContributorToolAtApprovalTimeFailsCleanly() {
        invokeCatalog();
        String id = store.list().getFirst().id();
        contributorAvailable.set(false);

        ApprovalService.Decision decision = service.approve(id, "owner");

        assertTrue(decision.accepted());
        assertEquals(0, calls.size());
        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, settled.status());
        assertFalse(settled.resultSummary().isBlank());
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void brokenContributorAtApprovalTimeFailsCleanlyWithoutLeaking() {
        invokeCatalog();
        String id = store.list().getFirst().id();
        contributorBroken.set(true);

        ApprovalService.Decision decision = service.approve(id, "owner");

        assertTrue(decision.accepted());
        assertEquals(0, calls.size());
        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, settled.status());
        assertFalse(settled.resultSummary().contains("remote endpoint detail"));
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void errorResultFromContributorToolMarksRequestFailed() {
        remoteExecutor.set(new ToolExecutor() {
            @Override
            public String execute(ToolExecutionRequest request, Object memoryId) {
                return executeWithContext(request, null).resultText();
            }

            @Override
            public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
                calls.add(request);
                return ToolExecutionResult.builder().isError(true).resultText("MCP_TOOL_UNAVAILABLE").build();
            }
        });
        invokeCatalog();
        String id = store.list().getFirst().id();

        service.approve(id, "owner");

        assertEquals(1, calls.size());
        ApprovalRequest settled = store.find(id).orElseThrow();
        assertEquals(ApprovalStatus.FAILED, settled.status());
        assertEquals("MCP_TOOL_UNAVAILABLE", settled.resultSummary());
        assertEquals(1, notifier.decided.size());
    }

    @Test
    void restartWhileApprovedOrExecutingMovesContributorRequestsToNeedsReviewWithoutReplay() {
        String canonical = ApprovalBinding.canonicalArguments(ARGS);
        String hash = ApprovalBinding.hash(TOOL, canonical);
        store.create(new ApprovalRequest("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", TOOL, canonical, hash,
                TOOL + " " + canonical, ORIGIN.memoryId(), ORIGIN.providerId(), ORIGIN.chatId(),
                ApprovalStatus.APPROVED, START, START.plus(Duration.ofHours(24)), START, "owner", null));
        store.create(new ApprovalRequest("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", TOOL, canonical, hash,
                TOOL + " " + canonical, ORIGIN.memoryId(), ORIGIN.providerId(), ORIGIN.chatId(),
                ApprovalStatus.EXECUTING, START, START.plus(Duration.ofHours(24)), START, "owner", "running"));

        service = newService();

        assertEquals(ApprovalStatus.NEEDS_REVIEW,
                store.find("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").orElseThrow().status());
        assertEquals(ApprovalStatus.NEEDS_REVIEW,
                store.find("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb").orElseThrow().status());
        assertEquals(0, calls.size());
        assertEquals(2, notifier.origin.size());
    }

    @SuppressWarnings("unchecked")
    private static <T> Instance<T> emptyInstance() {
        Instance<T> instance = mock(Instance.class);
        when(instance.isUnsatisfied()).thenReturn(true);
        when(instance.isResolvable()).thenReturn(false);
        when(instance.iterator()).thenAnswer(ignored -> List.<T> of().iterator());
        return instance;
    }

    @SuppressWarnings("unchecked")
    private static <T> Instance<T> singleInstance(T value) {
        Instance<T> instance = mock(Instance.class);
        when(instance.isUnsatisfied()).thenReturn(false);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(value);
        when(instance.iterator()).thenAnswer(ignored -> List.of(value).iterator());
        return instance;
    }

    private static final class RecordingNotifier implements ApprovalNotifier {
        final List<String> origin = new ArrayList<>();
        final List<ApprovalRequest> decided = new ArrayList<>();

        @Override
        public void notifyOrigin(ApprovalRequest request, String text) {
            origin.add(text);
        }

        @Override
        public void prompt(ApprovalRequest request, MessageCard card) {
        }

        @Override
        public void decided(ApprovalRequest request) {
            decided.add(request);
        }
    }

    private static final class TestConfig implements ApprovalConfig {
        @Override
        public Optional<List<String>> tools() {
            return Optional.empty();
        }

        @Override
        public Duration expiry() {
            return Duration.ofHours(24);
        }

        @Override
        public int maxPending() {
            return 10;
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
    }
}
