package dev.omatheusmesmo.qlawkus.permission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.quarkiverse.langchain4j.RegisterAiService;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PermissionEnforcementTest {

    private static final String TOOL = "readFile";
    private static final PermissionService.Actor ADMIN = PermissionService.Actor.admin("test");
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);

    @Inject
    QlawToolProvider provider;

    @Inject
    PermissionService permissions;

    @Inject
    ApprovalPolicy approvalPolicy;

    @Inject
    ToolAccessRegistry registry;

    @Inject
    PermissionPolicy policy;

    @Inject
    ApprovalService approvals;

    @Inject
    AgentConfig agentConfig;

    @AfterEach
    void reset() {
        permissions.reset(ADMIN, ORIGIN);
        approvals.list().stream()
                .filter(request -> request.status() == ApprovalStatus.PENDING)
                .forEach(request -> approvals.deny(request.id(), "test-cleanup"));
    }

    private Set<String> catalog() {
        return provider.provideTools(null).tools().keySet().stream().map(spec -> spec.name())
                .collect(Collectors.toSet());
    }

    @Test
    void aDeniedToolIsLeftOutOfTheCatalogTheModelSees() {
        assertTrue(catalog().contains(TOOL));

        permissions.setTool(TOOL, "deny", ADMIN, ORIGIN);

        assertFalse(catalog().contains(TOOL), "a denied tool must not be offered to the model at all");
        assertTrue(catalog().size() > 1, "other tools stay");
    }

    @Test
    void aDeniedCellHidesEveryToolOfItsClassInThatGroup() {
        String group = permissions.explain(TOOL).group();

        permissions.set(group, "read", "deny", ADMIN, ORIGIN);

        Set<String> names = catalog();
        registry.entries().stream()
                .filter(entry -> entry.accessClass().name().equals("READ"))
                .filter(entry -> permissions.explain(entry.tool()).group().equals(group))
                .forEach(entry -> assertFalse(names.contains(entry.tool()), entry.tool()));
    }

    @Test
    void anAskedToolGoesThroughTheApprovalGate() {
        assertFalse(approvalPolicy.requires(TOOL));

        permissions.setTool(TOOL, "ask", ADMIN, ORIGIN);

        assertTrue(approvalPolicy.requires(TOOL));
    }

    @Test
    void anAllowedToolIsNotGatedAndStaysInTheCatalog() {
        permissions.setTool(TOOL, "allow", ADMIN, ORIGIN);

        assertFalse(approvalPolicy.requires(TOOL));
        assertTrue(catalog().contains(TOOL));
    }

    @Test
    void theModelHasNoToolThatReachesThePermissionPolicy() throws Exception {
        Set<String> permissionTools = catalog().stream()
                .filter(name -> name.toLowerCase().contains("permission"))
                .collect(Collectors.toSet());
        assertEquals(Set.of("proposePermissionChange", "viewPermissions"), permissionTools);

        List<ToolAccessEntry> permissionEntries = registry.entries().stream()
                .filter(entry -> entry.origin().contains(".permission."))
                .toList();
        assertEquals(permissionTools, permissionEntries.stream().map(ToolAccessEntry::tool).collect(Collectors.toSet()));
        for (ToolAccessEntry entry : permissionEntries) {
            assertEquals(AccessClass.READ, entry.accessClass(), entry.tool());
            assertEquals(AccessSource.DECLARED, entry.source(), entry.tool());
        }

        RegisterAiService declaration = AgentService.class.getAnnotation(RegisterAiService.class);
        for (Class<?> declared : declaration.tools()) {
            assertFalse(declared.getPackageName().endsWith(".permission"), declared.getName());
            Arrays.stream(declared.getDeclaredMethods()).filter(method -> method.isAnnotationPresent(Tool.class))
                    .map(Method::getReturnType)
                    .forEach(type -> assertFalse(type.getName().contains(".permission."), type.getName()));
        }

        permissions.applyPreset("readonly", ADMIN, ORIGIN);
        assertTrue(catalog().contains("proposePermissionChange"));
        assertFalse(approvalPolicy.requires("proposePermissionChange"));

        permissions.applyPreset("ask-writes", ADMIN, ORIGIN);
        assertTrue(catalog().contains("proposePermissionChange"));
        assertFalse(approvalPolicy.requires("proposePermissionChange"));

        Path stateFile = Path.of(agentConfig.state().root(), PermissionStateFile.DIRECTORY_NAME, PermissionStateFile.FILE);
        String stateBefore = Files.exists(stateFile) ? Files.readString(stateFile) : "";
        int pendingBefore = approvals.pendingCount();

        ToolExecutor proposalExecutor = executorFor("proposePermissionChange");
        String tightenReply = proposalExecutor.execute(ToolExecutionRequest.builder()
                .name("proposePermissionChange")
                .arguments("{\"kind\":\"tool\",\"tool\":\"" + TOOL + "\",\"level\":\"deny\"}")
                .build(), "conv-tighten");
        assertTrue(tightenReply.contains("NOT been applied"), tightenReply);
        assertEquals(PermissionLevel.ALLOW, policy.levelOf(TOOL));
        assertEquals(pendingBefore + 1, approvals.pendingCount());
        assertEquals(stateBefore, Files.exists(stateFile) ? Files.readString(stateFile) : "");

        permissions.setTool(TOOL, "deny", ADMIN, ORIGIN);
        String stateAfterAdmin = Files.readString(stateFile);
        String loosenReply = proposalExecutor.execute(ToolExecutionRequest.builder()
                .name("proposePermissionChange")
                .arguments("{\"kind\":\"tool\",\"tool\":\"" + TOOL + "\",\"level\":\"allow\"}")
                .build(), "conv-loosen");
        assertTrue(loosenReply.contains("NOT been applied"), loosenReply);
        assertEquals(PermissionLevel.DENY, policy.levelOf(TOOL));
        assertEquals(pendingBefore + 2, approvals.pendingCount());
        assertEquals(stateAfterAdmin, Files.readString(stateFile));
    }

    private ToolExecutor executorFor(String name) {
        return provider.provideTools(null).tools().entrySet().stream()
                .filter(entry -> entry.getKey().name().equals(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow();
    }
}
