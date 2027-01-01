package dev.omatheusmesmo.qlawkus.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.compose.ConfigOverridesAdminService;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.RuntimeToggleConfig;
import dev.omatheusmesmo.qlawkus.config.RuntimeToggleWriter;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigMetadataIndex;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigPropertyMetadata;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionState;
import dev.omatheusmesmo.qlawkus.permission.PermissionStateFile;
import dev.omatheusmesmo.qlawkus.permission.TemporaryGrants;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.quarkus.runtime.annotations.ConfigPhase;
import tools.jackson.databind.json.JsonMapper;

class SettingsImportTest {

    private static final String GUARDED = "it guards this agent or belongs to the place it runs in, so set it here yourself";
    private static final String BUILD_TIME = "qlawkus.brag.enabled";
    private static final String UNKNOWN = "this release has no such setting";
    private static final AgentDeliveryContext.Snapshot NO_ORIGIN = new AgentDeliveryContext.Snapshot(null, null, null);
    private static final ToolAccessRegistry REGISTRY = new ToolAccessRegistry(List.of(
            entry("deleteEvent", AccessClass.DELETE, "tools.google.calendar.CalendarTool"),
            entry("sendEmail", AccessClass.SEND, "tools.google.gmail.GmailTool")));

    @TempDir
    Path root;

    private final List<String> asked = new ArrayList<>();
    private AgentConfig agent;
    private RuntimeToggleWriter runtime;
    private ConfigOverridesAdminService build;
    private PermissionPolicy policy;
    private PermissionService permissions;
    private SettingsImport part;

    @BeforeEach
    void setUp() {
        ConfigMetadataIndex documented = new ConfigMetadataIndex(JsonMapper.shared());
        RuntimeToggleConfig toggles = mock(RuntimeToggleConfig.class);
        when(toggles.overridePath()).thenReturn(root.resolve("runtime.yml").toString());
        runtime = new RuntimeToggleWriter(toggles, documented);
        agent = mock(AgentConfig.class, Answers.RETURNS_DEEP_STUBS);
        when(agent.state().root()).thenReturn(root.toString());
        build = new ConfigOverridesAdminService(agent, documented);
        ApprovalGate gate = mock(ApprovalGate.class);
        when(gate.requestOwnerAction(anyString(), anyString(), anyString(), any())).thenAnswer(call -> {
            asked.add(call.getArgument(2));
            return Optional.of("request");
        });
        PermissionStateFile file = new PermissionStateFile(root.resolve("permissions"));
        policy = new PermissionPolicy(PermissionState.empty(), List.of(), REGISTRY, file);
        permissions = new PermissionService(policy, file,
                new TemporaryGrants(new PermissionAuditLog(root.resolve("permissions"), 5), Clock.systemUTC(),
                        Duration.ofHours(1), policy, conversation -> true),
                gate, tool -> Optional.empty(), Clock.systemUTC());
        part = new SettingsImport(runtime, build, documented, permissions);
    }

    private static ToolAccessEntry entry(String tool, AccessClass accessClass, String bean) {
        return new ToolAccessEntry(tool, accessClass, AccessSource.INFERRED, "dev.omatheusmesmo.qlawkus." + bean + "#" + tool);
    }

    @Test
    void aSettingIsWrittenWhereThisReleaseReadsItAndTheOneHereStays() throws IOException {
        runtime.setToggle("qlawkus.memory-review.cron", "0 0 1 * * ?");
        String[] archive = { "settings/runtime.json", """
                {"qlawkus.memory-curation.enabled":"false","qlawkus.memory-review.cron":"0 0 2 * * ?",\
                "qlawkus.agent.timezone":"[redacted]","qlawkus.agent.lost":"1","quarkus.log.level":"DEBUG"}""" };

        assertEquals(Map.of("qlawkus.memory-curation.enabled", "saved", "qlawkus.memory-review.cron",
                "it is set to something else here", "qlawkus.agent.timezone", "the export had hidden its value",
                "qlawkus.agent.lost", UNKNOWN, "quarkus.log.level", GUARDED), load(ImportMode.ADD, archive));
        assertEquals(Map.of("qlawkus.memory-review.cron", "0 0 1 * * ?", "qlawkus.memory-curation.enabled", "false"),
                runtime.all());

        Map<String, String> again = load(ImportMode.REPLACE, archive);
        assertEquals("unchanged", again.get("qlawkus.memory-curation.enabled"));
        assertEquals("saved", again.get("qlawkus.memory-review.cron"));
        assertEquals("0 0 2 * * ?", runtime.all().get("qlawkus.memory-review.cron"));
    }

    @Test
    void aSettingOfTheBuildIsOnlyStaged() throws IOException {
        ConfigMetadataIndex documented = mock(ConfigMetadataIndex.class);
        when(documented.find(BUILD_TIME)).thenReturn(Optional.of(new ConfigPropertyMetadata(BUILD_TIME, "qlawkus.brag", null,
                ConfigPhase.BUILD_AND_RUN_TIME_FIXED, "boolean", "boolean", "true", false, List.of(), null)));
        build = new ConfigOverridesAdminService(agent, documented);
        part = new SettingsImport(runtime, build, documented, permissions);
        String[] archive = { "settings/runtime.json", "{\"" + BUILD_TIME + "\":\"false\"}" };

        assertEquals(Map.of(BUILD_TIME, "saved"), load(ImportMode.ADD, archive));

        assertEquals(Map.of(), runtime.all());
        assertTrue(build.currentState().staged().contains(BUILD_TIME));
        assertEquals(Map.of(BUILD_TIME, "unchanged"), load(ImportMode.ADD, archive));
    }

    @ParameterizedTest
    @ValueSource(strings = { "qlawkus.approval.tools", "qlawkus.approval.hold-unseen-addresses",
            "qlawkus.messaging.auth.allowed-users", "qlawkus.sandbox.egress.mode", "qlawkus.shell.allowlist",
            "qlawkus.permissions.preset", "qlawkus.egress.allow", "qlawkus.guard.exposure", "qlawkus.redaction.enabled",
            "qlawkus.mcp.servers.example.command", "qlawkus.skill-hub.approval-mode", "qlawkus.admin.argon2.enabled",
            "qlawkus.google.calendar.require-approval", "qlawkus.google.drive.trash-needs-approval",
            "qlawkus.heartbeat.unattended", "qlawkus.specialists.allowed-models", "qlawkus.console.session.max-lifetime",
            "qlawkus.console.voice.allowed-origins", "qlawkus.agent.state.root", "qlawkus.skills.roots",
            "qlawkus.cognition.backend", "qlawkus.model.fallback.ollama.base-url", "qlawkus.web-fetch.blocked-domains",
            "qlawkus.messaging.discord.bot-token", "qlawkus.something-new.enabled", "qlawkus.agent", "other.agent.x" })
    void aSettingThatGuardsTheAgentNeverComesIn(String name) throws IOException {
        for (ImportMode mode : ImportMode.values()) {
            assertEquals(Map.of(name, GUARDED), load(mode, "settings/runtime.json", "{\"" + name + "\":\"true\"}",
                    "settings/build.json", "{\"" + name + "\":\"true\"}"));
        }
        assertFalse(runtime.all().containsKey(name));
    }

    @Test
    void aPermissionIsTightenedAtOnceAndLoosenedOnlyByTheOwner() throws IOException {
        permissions.set("calendar", "delete", "deny", Actor.admin("owner"), NO_ORIGIN);
        String archive = """
                {"defaults":{"execute":"deny"},"groups":{"calendar":{"delete":"ask"},"gmail":{"send":"deny"},\
                "lost":{"send":"ask"}},"tools":{"deleteEvent":"allow"}}""";

        Map<String, String> done = load(ImportMode.REPLACE, "settings/permissions.json", archive);

        assertEquals(Map.of("permission default execute", "saved", "permission calendar delete",
                "it would go from deny to ask, so it waits for you among the approvals", "permission gmail send", "saved",
                "permission lost send", "this agent has no such tools", "tool deleteEvent",
                "it would go from deny to allow, so it waits for you among the approvals"), done);
        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
        assertEquals(PermissionLevel.DENY, policy.levelOf("sendEmail"));
        assertEquals(2, asked.size(), asked.toString());
        assertEquals("unchanged", load(ImportMode.ADD, "settings/permissions.json", archive).get("permission gmail send"));
    }

    @Test
    void aPermissionTheOwnerSetHereStaysUnlessItIsReplaced() throws IOException {
        permissions.set("calendar", "delete", "ask", Actor.admin("owner"), NO_ORIGIN);
        String[] archive = { "settings/permissions.json", "{\"groups\":{\"calendar\":{\"delete\":\"deny\"}}}" };

        assertEquals(Map.of("permission calendar delete", "you set it to ask here"), load(ImportMode.ADD, archive));
        assertEquals(PermissionLevel.ASK, policy.levelOf("deleteEvent"));

        assertEquals(Map.of("permission calendar delete", "saved"), load(ImportMode.REPLACE, archive));
        assertEquals(PermissionLevel.DENY, policy.levelOf("deleteEvent"));
    }

    @Test
    void permissionsOfAnotherReleaseAreLeftOut() throws IOException {
        assertEquals(Map.of("permissions", "they are not permissions this release can read"),
                load(ImportMode.ADD, "settings/permissions.json", "{\"defaults\":{\"teleport\":\"ask\"}}"));
    }

    private Map<String, String> load(ImportMode mode, String... entries) throws IOException {
        Map<String, String> done = new LinkedHashMap<>();
        try (ImportSource source = ImportSource.open(Archives.of(root, entries), ImportSource.Limits.DEFAULT)) {
            for (ImportItem item : part.plan(ImportEntries.of(source, part.name()), mode)) {
                if (item.change() != null) {
                    item.change().run();
                }
                done.put(item.name(), item.skipped() != null ? item.skipped() : item.change() == null ? "unchanged" : "saved");
            }
        }
        return done;
    }
}
