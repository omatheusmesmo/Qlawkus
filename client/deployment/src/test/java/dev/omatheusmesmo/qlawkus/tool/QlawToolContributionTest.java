package dev.omatheusmesmo.qlawkus.tool;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;

class QlawToolContributionTest {

    private static final String HELD = "Waiting for the owner's approval.";

    @Test
    void dynamicToolsAreResolvedAgainOnEachTurn() {
        var current = new AtomicReference<>(result("mcp_first", (request, memory) -> "first"));
        var provider = provider(request -> current.get());
        assertEquals("mcp_first", provider.provideTools(null).tools().keySet().iterator().next().name());
        current.set(result("mcp_second", (request, memory) -> "second"));
        assertEquals("mcp_second", provider.provideTools(null).tools().keySet().iterator().next().name());
    }

    @Test
    void aBrokenContributorDoesNotHideOtherTools() {
        QlawToolContributor broken = request -> {
            throw new IllegalStateException("private endpoint detail");
        };
        var provider = provider(broken, request -> result("mcp_available", (call, memory) -> "ok"));
        assertEquals(1, provider.provideTools(null).tools().size());
    }

    @Test
    void duplicateNamesCannotSilentlyRedirectCalls() {
        QlawToolContributor first = request -> result("duplicate", (call, memory) -> "first");
        QlawToolContributor second = request -> result("duplicate", (call, memory) -> "second");
        assertThrows(IllegalStateException.class, () -> provider(first, second).provideTools(null));
    }

    @Test
    void structuredExecutionPreservesContextAndErrorWhileUsingTheCommonMeters() {
        ToolExecutor delegate = mock(ToolExecutor.class);
        var request = ToolExecutionRequest.builder().id("call-1").name("mcp_test").arguments("{}").build();
        var context = mock(InvocationContext.class);
        when(context.chatMemoryId()).thenReturn("conversation");
        var expected = ToolExecutionResult.builder().resultText("unavailable").isError(true).build();
        when(delegate.executeWithContext(request, context)).thenReturn(expected);
        var provider = provider(ignored -> result("mcp_test", delegate));
        var executor = provider.provideTools(null).tools().values().iterator().next();
        assertSame(expected, executor.executeWithContext(request, context));
        verify(provider.streamedTools).enter("conversation");
        verify(provider.meters).tool(eq("mcp_test"), any(), eq(ToolOutcome.ERROR));
        verify(delegate).executeWithContext(request, context);
    }

    @Test
    void contributedPayloadsStayOutOfSpansEvenWhenLocalCaptureIsEnabled() {
        var exporter = InMemorySpanExporter.create();
        try (var tracing = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()) {
            var provider = provider(ignored -> result("mcp_test", (call, memory) -> "remote-private-result"));
            provider.tracer = instances(tracing.get("test"));
            provider.includeToolArguments = true;
            provider.includeToolResult = true;
            var executor = provider.provideTools(null).tools().values().iterator().next();
            assertEquals("remote-private-result", executor.execute(ToolExecutionRequest.builder()
                    .id("call").name("mcp_test").arguments("private-argument").build(), "memory"));
            var span = exporter.getFinishedSpanItems().getFirst();
            assertEquals("mcp_test", span.getAttributes().get(AttributeKey.stringKey("gen_ai.tool.name")));
            assertNull(span.getAttributes().get(AttributeKey.stringKey("gen_ai.tool.call.arguments")));
            assertNull(span.getAttributes().get(AttributeKey.stringKey("gen_ai.tool.call.result")));
        }
    }

    @Test
    void insideACrewWorkerARemoteToolTheMatrixHoldsWaitsForTheOwner() {
        var provider = provider(request -> result("mcp_write", (call, memory) -> "ran"));
        provider.delivery = new AgentDeliveryContext();
        provider.approvalPolicy = mock(ApprovalPolicy.class);
        provider.permissions = name -> PermissionLevel.ALLOW;
        provider.delivery.set("qlawkus-crew-0123456789abcdef-research", "discord", "chat");
        try {
            assertEquals("ran", callOnly(provider));

            when(provider.approvalPolicy.requires("mcp_write")).thenReturn(true);
            when(provider.approvals.requestApproval(eq("mcp_write"), any(), any(), any())).thenReturn(HELD);
            assertEquals(HELD, callOnly(provider));

            provider.permissions = name -> PermissionLevel.DENY;
            assertTrue(provider.provideTools(null).tools().isEmpty());
        } finally {
            provider.delivery.clear();
        }
    }

    @Test
    void insideAHeartbeatARemoteToolTheMatrixHoldsWaitsForTheOwner() {
        var provider = provider(request -> result("mcp_write", (call, memory) -> "ran"));
        provider.delivery = new AgentDeliveryContext();
        provider.approvalPolicy = mock(ApprovalPolicy.class);
        provider.permissions = name -> PermissionLevel.ALLOW;
        provider.delivery.set(ConversationId.HEARTBEAT, "discord", "chat");
        try {
            assertEquals("ran", callOnly(provider));

            when(provider.approvalPolicy.requires("mcp_write")).thenReturn(true);
            when(provider.approvals.requestApproval(eq("mcp_write"), any(), any(), any())).thenReturn(HELD);
            assertEquals(HELD, callOnly(provider));

            provider.permissions = name -> PermissionLevel.DENY;
            assertTrue(provider.provideTools(null).tools().isEmpty());
        } finally {
            provider.delivery.clear();
        }
    }

    @Test
    void inAnOwnerConversationARemoteToolTheMatrixHoldsWaitsForTheOwnerToo() {
        var provider = provider(request -> result("mcp_write", (call, memory) -> "ran"));
        provider.delivery = new AgentDeliveryContext();
        provider.approvalPolicy = mock(ApprovalPolicy.class);
        when(provider.approvalPolicy.requires("mcp_write")).thenReturn(true);
        when(provider.approvals.requestApproval(eq("mcp_write"), any(), any(), any())).thenReturn(HELD);
        provider.delivery.set(ConversationId.SHARED, "discord", "chat");
        try {
            assertEquals(HELD, callOnly(provider));
        } finally {
            provider.delivery.clear();
        }
    }

    private static String callOnly(QlawToolProvider provider) {
        var executor = provider.provideTools(null).tools().values().iterator().next();
        return executor.execute(ToolExecutionRequest.builder().id("c").name("mcp_write").arguments("{}").build(), "m");
    }

    @Test
    void aToolAnExtensionWithholdsIsNotOffered() {
        var provider = provider(request -> result("mcp_hidden", (call, memory) -> "ok"));
        provider.availability = instances(name -> !"mcp_hidden".equals(name));
        assertTrue(provider.provideTools(null).tools().isEmpty());
    }

    private static ToolProviderResult result(String name, ToolExecutor executor) {
        return ToolProviderResult.builder().add(ToolSpecification.builder().name(name).description("test").build(), executor)
                .build();
    }

    private static QlawToolProvider provider(QlawToolContributor... contributors) {
        var provider = new QlawToolProvider();
        provider.extensionTools = instances();
        provider.contributors = instances(contributors);
        provider.tracer = instances();
        provider.approvalPolicy = mock(ApprovalPolicy.class);
        provider.approvals = mock(ApprovalGate.class);
        provider.delivery = new AgentDeliveryContext();
        provider.meters = mock(AgentMeters.class);
        provider.streamedTools = mock(StreamedToolContext.class);
        when(provider.streamedTools.enter(any())).thenReturn(StreamedToolContext.Entered.NONE);
        return provider;
    }

    @SafeVarargs
    private static <T> Instance<T> instances(T... values) {
        @SuppressWarnings("unchecked")
        Instance<T> instance = mock(Instance.class);
        when(instance.isUnsatisfied()).thenReturn(values.length == 0);
        when(instance.isResolvable()).thenReturn(values.length == 1);
        when(instance.iterator()).thenAnswer(ignored -> List.of(values).iterator());
        if (values.length > 0) {
            when(instance.get()).thenReturn(values[0]);
        }
        return instance;
    }
}
