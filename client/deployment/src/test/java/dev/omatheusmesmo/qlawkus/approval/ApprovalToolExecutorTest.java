package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrantCoverage;

class ApprovalToolExecutorTest {

    private static final String ARGS = "{\"to\":\"ana@example.com\"}";

    @Test
    void aToolThatIsNotNamedInTheConfigurationRunsExactlyAsBefore() {
        CountingExecutor delegate = new CountingExecutor();
        ApprovalToolExecutor gate = gate(delegate, name -> ApprovalPolicy.Wait.NONE, new RecordingApprovals());

        String result = gate.execute(request("sendEmail"), "telegram:42");

        assertEquals("delegate-ran", result);
        assertEquals(1, delegate.calls);
    }

    @Test
    void aGatedToolIsNotRunAndTheModelIsToldWhyOnTheExecutePath() {
        CountingExecutor delegate = new CountingExecutor();
        RecordingApprovals approvals = new RecordingApprovals();
        ApprovalToolExecutor gate = gate(delegate, name -> ApprovalPolicy.Wait.OWNER_RULE, approvals);

        String result = gate.execute(request("sendEmail"), "telegram:42");

        assertEquals(0, delegate.calls);
        assertEquals("pending-text", result);
        assertEquals("sendEmail", approvals.toolName);
        assertEquals(ARGS, approvals.arguments);
        assertEquals("telegram:42", approvals.memoryId);
        assertTrue(approvals.grantable);
    }

    @Test
    void aGatedToolIsNotRunAndTheModelIsToldWhyOnTheContextPath() {
        CountingExecutor delegate = new CountingExecutor();
        ApprovalToolExecutor gate = gate(delegate, name -> ApprovalPolicy.Wait.OWNER_RULE, new RecordingApprovals());

        ToolExecutionResult result = gate.executeWithContext(request("sendEmail"), null);

        assertEquals(0, delegate.calls);
        assertFalse(result.isError());
        assertEquals("pending-text", result.resultText());
    }

    @Test
    void theContextPathRunsAnUngatedToolThroughTheDelegate() {
        CountingExecutor delegate = new CountingExecutor();
        ApprovalToolExecutor gate = gate(delegate, name -> ApprovalPolicy.Wait.NONE, new RecordingApprovals());

        ToolExecutionResult result = gate.executeWithContext(request("readFile"), null);

        assertEquals(1, delegate.calls);
        assertEquals("delegate-ran", result.resultText());
    }

    @Test
    void aCallAGrantCoversRunsWithoutAskingTheOwnerOnBothPaths() {
        CountingExecutor delegate = new CountingExecutor();
        RecordingApprovals approvals = new RecordingApprovals();
        ApprovalToolExecutor gate = granted(delegate, name -> ApprovalPolicy.Wait.OWNER_RULE,
                (tool, conversation) -> "sendEmail".equals(tool) && "telegram:42".equals(conversation), approvals);

        assertEquals("delegate-ran", gate.execute(request("sendEmail"), "telegram:42"));
        assertEquals("delegate-ran", gate.executeWithContext(request("sendEmail"),
                InvocationContext.builder().chatMemoryId("telegram:42").build()).resultText());

        assertEquals(2, delegate.calls);
        assertEquals(0, approvals.calls);
    }

    @Test
    void aCallAGrantCoversForAnotherConversationStillAsks() {
        CountingExecutor delegate = new CountingExecutor();
        RecordingApprovals approvals = new RecordingApprovals();
        ApprovalToolExecutor gate = granted(delegate, name -> ApprovalPolicy.Wait.OWNER_RULE,
                (tool, conversation) -> "telegram:42".equals(conversation), approvals);

        assertEquals("pending-text", gate.execute(request("sendEmail"), "telegram:99"));

        assertEquals(0, delegate.calls);
    }

    @Test
    void aGuardNeverRunsUnderAGrantAndItsCardOffersNone() {
        CountingExecutor delegate = new CountingExecutor();
        RecordingApprovals approvals = new RecordingApprovals();
        ApprovalToolExecutor gate = granted(delegate, name -> ApprovalPolicy.Wait.GUARD,
                (tool, conversation) -> true, approvals);

        assertEquals("pending-text", gate.execute(request("sendEmail"), "telegram:42"));

        assertEquals(0, delegate.calls);
        assertFalse(approvals.grantable);
    }

    @Test
    void aCallAholdHoldsNeverRunsUnderAGrant() {
        CountingExecutor delegate = new CountingExecutor();
        ApprovalToolExecutor gate = new ApprovalToolExecutor("sendEmail", delegate,
                name -> ApprovalPolicy.Wait.OWNER_RULE, (tool, arguments, memoryId) -> true,
                (tool, conversation) -> true, new RecordingApprovals(), new AgentDeliveryContext());

        assertEquals("pending-text", gate.execute(request("sendEmail"), "telegram:42"));

        assertEquals(0, delegate.calls);
    }

    @Test
    void aGrantIsOnlyAskedAboutWhenAnOwnerRuleHoldsTheCall() {
        CountingExecutor delegate = new CountingExecutor();
        CountingCoverage coverage = new CountingCoverage();
        ApprovalToolExecutor gate = new ApprovalToolExecutor("sendEmail", delegate,
                name -> ApprovalPolicy.Wait.NONE, ApprovalToolExecutor.CallHold.NONE, coverage,
                new RecordingApprovals(), new AgentDeliveryContext());

        assertEquals("delegate-ran", gate.execute(request("sendEmail"), "telegram:42"));

        assertEquals(0, coverage.asks);
    }

    private static ApprovalToolExecutor gate(ToolExecutor delegate, Function<String, ApprovalPolicy.Wait> rule,
            ApprovalGate approvals) {
        return granted(delegate, rule, (tool, conversation) -> false, approvals);
    }

    private static ApprovalToolExecutor granted(ToolExecutor delegate, Function<String, ApprovalPolicy.Wait> rule,
            TemporaryGrantCoverage coverage, ApprovalGate approvals) {
        return new ApprovalToolExecutor("sendEmail", delegate, rule, ApprovalToolExecutor.CallHold.NONE, coverage,
                approvals, new AgentDeliveryContext());
    }

    private static ToolExecutionRequest request(String name) {
        return ToolExecutionRequest.builder().id("call-1").name(name).arguments(ARGS).build();
    }

    private static final class CountingCoverage implements TemporaryGrantCoverage {

        int asks;

        @Override
        public boolean covers(String toolName, String conversation) {
            asks++;
            return false;
        }
    }

    private static final class CountingExecutor implements ToolExecutor {

        int calls;

        @Override
        public String execute(ToolExecutionRequest request, Object memoryId) {
            calls++;
            return "delegate-ran";
        }

        @Override
        public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
            calls++;
            return ToolExecutionResult.builder().resultText("delegate-ran").build();
        }
    }

    private static final class RecordingApprovals implements ApprovalGate {

        int calls;
        String toolName;
        String arguments;
        String memoryId;
        Boolean grantable;

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin) {
            return requestApproval(toolName, rawArguments, memoryId, origin, false);
        }

        @Override
        public String requestApproval(String toolName, String rawArguments, String memoryId,
                AgentDeliveryContext.Snapshot origin, boolean grantable) {
            calls++;
            this.toolName = toolName;
            this.arguments = rawArguments;
            this.memoryId = memoryId;
            this.grantable = grantable;
            return "pending-text";
        }

        @Override
        public Optional<String> requestOwnerAction(String action, String arguments, String preview,
                AgentDeliveryContext.Snapshot origin) {
            return Optional.empty();
        }

        @Override
        public int pendingCount() {
            return 0;
        }
    }
}
