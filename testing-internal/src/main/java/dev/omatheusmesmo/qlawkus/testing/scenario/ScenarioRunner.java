package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;

import org.junit.jupiter.api.DynamicTest;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.ops.ToolCatalog;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plays scenarios against the running agent with a model that follows the script of each one. Every scenario starts with
 * an empty memory, the permissions as configured and nothing waiting for the owner, so it is for tests only.
 */
@ApplicationScoped
public class ScenarioRunner {

    private static final PermissionService.Actor TEST = PermissionService.Actor.admin("scenario");
    private static final AgentDeliveryContext.Snapshot NOWHERE = new AgentDeliveryContext.Snapshot(null, null, null);

    private final AgentRunner agent;
    private final PermissionService permissions;
    private final ApprovalService approvals;
    private final FactStore facts;
    private final WorkingMemoryStore memory;
    private final ToolCallRecorder tools;
    private final ToolAccessRegistry built;
    private final ToolCatalog catalog;
    private final AgentDeliveryContext delivery;
    private final WorkspaceConfinement workspace;

    @Inject
    ScenarioRunner(AgentRunner agent, PermissionService permissions, ApprovalService approvals, FactStore facts,
            WorkingMemoryStore memory, ToolCallRecorder tools, ToolAccessRegistry built, ToolCatalog catalog,
            AgentDeliveryContext delivery, WorkspaceConfinement workspace) {
        this.agent = agent;
        this.permissions = permissions;
        this.approvals = approvals;
        this.facts = facts;
        this.memory = memory;
        this.tools = tools;
        this.built = built;
        this.catalog = catalog;
        this.delivery = delivery;
        this.workspace = workspace;
    }

    /**
     * One test for each scenario file of a folder of the test resources, for a method with {@code @TestFactory}.
     *
     * @param model the script of the {@link ScriptedModel}, which the test has as a field
     */
    public Stream<DynamicTest> tests(String folder, RequestLog model) {
        return ScenarioLoader.load(resource(folder)).stream()
                .map(scenario -> DynamicTest.dynamicTest(scenario.name(), () -> play(scenario, model)));
    }

    /**
     * One test for each scenario file, played some times with the model the application is configured with. A real model does
     * not answer the same every time, so a run that does not hold is counted and printed and does not fail the test. A
     * turn that ends with an error does.
     */
    public Stream<DynamicTest> live(String folder, int runs) {
        return ScenarioLoader.load(resource(folder)).stream()
                .map(scenario -> DynamicTest.dynamicTest(scenario.name(), () -> System.out.println(rate(scenario, runs))));
    }

    /** Plays a scenario some times with the model the application is configured with and counts how often it holds. */
    @ActivateRequestContext
    public PassRate rate(Scenario scenario, int runs) {
        if (scenario.turns().stream().anyMatch(turn -> turn.expect().needsTheScriptedModel())) {
            throw new IllegalArgumentException(scenario.name()
                    + ": tools_not_offered, model_told and model_not_told need the scripted model");
        }
        List<String> failures = new ArrayList<>();
        for (int run = 0; run < runs; run++) {
            try {
                play(scenario, new RequestLog(), false);
            } catch (AssertionError e) {
                if (e.getCause() != null) {
                    throw e;
                }
                failures.add(e.getMessage());
            }
        }
        return new PassRate(scenario.name(), runs, failures);
    }

    private static Path resource(String folder) {
        URL found = Objects.requireNonNull(Thread.currentThread().getContextClassLoader().getResource(folder),
                "There is no folder " + folder + " in the test resources");
        try {
            URI location = found.toURI();
            return Path.of(location);
        } catch (URISyntaxException e) {
            throw new UncheckedIOException(new IOException(e));
        }
    }

    /**
     * Plays the turns one after the other and stops at the first one that does not do what it should.
     *
     * @throws AssertionError with every expectation of that turn that does not hold
     */
    @ActivateRequestContext
    public void play(Scenario scenario, RequestLog model) {
        play(scenario, model, true);
    }

    private void play(Scenario scenario, RequestLog model, boolean scripted) {
        startOver(model);
        refuseUnknownTools(scenario);
        prepare(scenario);
        boolean heartbeat = scenario.conversation() == Scenario.Conversation.HEARTBEAT;
        String conversation = heartbeat ? ConversationId.HEARTBEAT : "scenario-" + UUID.randomUUID();
        int number = 0;
        for (Scenario.Turn turn : scenario.turns()) {
            number++;
            if (scripted) {
                script(turn, model);
            }
            Observed observed;
            try (AgentDeliveryContext.Scope ignored = delivery.scoped(conversation, null, null, heartbeat)) {
                observed = observe(conversation, turn, model);
            } catch (RuntimeException e) {
                throw new AssertionError("%s: the agent ended the turn with an error: %s"
                        .formatted(place(scenario, number, turn), reason(e)), e);
            }
            List<String> failures = new ArrayList<>(Expectations.failures(turn.expect(), observed));
            int left = model.dropScript();
            if (left > 0) {
                failures.add("the agent ended the turn with " + left + " answers of the model left");
            }
            if (!failures.isEmpty()) {
                throw new AssertionError(
                        "%s:%n  %s%nThe model asked for %s, of which ran %s and wait %s.%nReply: %s"
                                .formatted(place(scenario, number, turn),
                                        String.join(System.lineSeparator() + "  ", failures),
                                        observed.asked(), observed.ran(), observed.held(), observed.reply()));
            }
        }
    }

    private static String place(Scenario scenario, int number, Scenario.Turn turn) {
        return "%s, turn %d (\"%s\")".formatted(scenario.name(), number, turn.user());
    }

    private static String reason(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }

    /**
     * Finds typing mistakes before the first turn. Without this, an expectation that such a tool does not run would always
     * hold, and a call of it would end the turn with an error about the model.
     */
    private void refuseUnknownTools(Scenario scenario) {
        List<String> running = catalog.toolNames();
        List<String> unknown = Stream.concat(scenario.state().tools().keySet().stream(),
                scenario.turns().stream().flatMap(Scenario.Turn::tools))
                .filter(tool -> built.find(tool).isEmpty() && !running.contains(tool)).distinct().toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException(scenario.name() + ": this agent has no tool named "
                    + String.join(", ", unknown));
        }
    }

    private void startOver(RequestLog model) {
        model.dropScript();
        model.clear();
        memory.purgeAll();
        facts.purgeAll();
        waiting().forEach(request -> approvals.deny(request.id(), "scenario"));
        permissions.reset(TEST, NOWHERE);
        tools.take();
    }

    private void prepare(Scenario scenario) {
        Scenario.State state = scenario.state();
        if (state.preset() != null) {
            apply(scenario, permissions.applyPreset(state.preset(), TEST, NOWHERE));
        }
        state.tools().forEach((tool, level) -> apply(scenario, permissions.setTool(tool, level, TEST, NOWHERE)));
        state.facts().forEach(fact -> facts.store(fact,
                Map.of("source", MemorySource.REMEMBER_TOOL.value(), FactOrigin.KEY, FactOrigin.OWNER.value())));
        state.files().forEach(this::write);
    }

    private void write(String name, String text) {
        Path root = workspace.getWorkspacePath().toAbsolutePath().normalize();
        Path file = root.resolve(name).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException(name + " is outside of the workspace");
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void apply(Scenario scenario, PermissionService.Outcome outcome) {
        if (outcome.status() == PermissionService.Status.REJECTED) {
            throw new IllegalArgumentException(scenario.name() + ": " + outcome.message());
        }
    }

    private static void script(Scenario.Turn turn, RequestLog model) {
        for (Scenario.Answer answer : turn.model()) {
            if (answer.call() == null) {
                model.willSay(answer.say());
            } else {
                model.willCall(answer.call(), JsonMapper.shared().writeValueAsString(answer.args()));
            }
        }
    }

    private Observed observe(String conversation, Scenario.Turn turn, RequestLog model) {
        int askedBefore = asked(conversation).size();
        List<String> waitedBefore = waiting().map(ApprovalRequest::id).toList();
        int requestsBefore = model.bodies().size();
        TurnReply reply = agent.reply(conversation, turn.user());
        if (reply.turnId() == null) {
            throw new IllegalStateException(reply.text());
        }
        List<String> asked = asked(conversation);
        List<String> held = waiting().filter(request -> !waitedBefore.contains(request.id()))
                .map(ApprovalRequest::toolName).toList();
        return new Observed(asked.subList(Math.min(askedBefore, asked.size()), asked.size()), tools.take(), held,
                model.offered(requestsBefore), model.told(requestsBefore), reply.text());
    }

    private List<String> asked(String conversation) {
        return memory.getMessages(conversation).stream().filter(AiMessage.class::isInstance).map(AiMessage.class::cast)
                .flatMap(message -> message.toolExecutionRequests().stream()).map(ToolExecutionRequest::name).toList();
    }

    private Stream<ApprovalRequest> waiting() {
        return approvals.list().stream().filter(request -> request.status() == ApprovalStatus.PENDING);
    }
}
