package dev.omatheusmesmo.qlawkus.tool;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.approval.ApprovalToolExecutor;
import dev.omatheusmesmo.qlawkus.approval.ApprovedToolExecutors;
import dev.omatheusmesmo.qlawkus.approval.UnseenAddressGuard;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.crew.CrewNoteDelivery;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.MeteredToolExecutor;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.ToolPermissions;
import dev.omatheusmesmo.qlawkus.tool.quarantine.QuarantineToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.quarantine.ToolQuarantine;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuard;
import dev.omatheusmesmo.qlawkus.tool.reread.RereadGuardToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.shell.FileTool;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tracing.TracedToolExecutor;
import io.opentelemetry.api.trace.Tracer;
import io.quarkus.arc.ClientProxy;
import io.quarkus.logging.Log;

@ApplicationScoped
public class QlawToolProvider implements ToolProvider, ApprovedToolExecutors {

    /** The tools of each bean class, read by reflection once: the catalog is built again on every round of a turn. */
    private static final ClassValue<List<DeclaredTool>> DECLARED = new ClassValue<>() {
        @Override
        protected List<DeclaredTool> computeValue(Class<?> beanClass) {
            return ToolSpecifications.toolSpecificationsFrom(beanClass).stream()
                    .map(spec -> new DeclaredTool(spec, findToolMethod(beanClass, spec))).toList();
        }
    };

    @Inject
    @QlawTool
    public Instance<Object> extensionTools;

    @Inject
    public Instance<QlawToolContributor> contributors;

    @Inject
    Instance<ToolAvailability> availability;

    @Inject
    Instance<ToolCallVeto> vetoes;

    @Inject
    Instance<CrewNoteDelivery> noteDelivery;

    @Inject
    AgentMeters meters;

    @Inject
    StreamedToolContext streamedTools;

    @Inject
    SecretRedactor redactor;

    @Inject
    ToolQuarantine quarantine;

    @Inject
    RereadGuard rereads;

    @Inject
    ToolPermissions permissions;

    @Inject
    ApprovalGate approvals;

    @Inject
    ApprovalPolicy approvalPolicy;

    @Inject
    UnseenAddressGuard addresses;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    Toolkits toolkits;

    @Inject
    AgentConfig config;

    @Inject
    Instance<Tracer> tracer;

    @ConfigProperty(name = "quarkus.langchain4j.tracing.include-tool-arguments", defaultValue = "false")
    boolean includeToolArguments;

    @ConfigProperty(name = "quarkus.langchain4j.tracing.include-tool-result", defaultValue = "false")
    boolean includeToolResult;

    /**
     * The chain for each {@code @QlawTool} tool is
     * {@code Traced(Metered(ContextBridging(Veto(ApprovalGate(Quarantine(Default))))))}. The veto refuses every
     * call of a conversation whose work is over (a cancelled crew worker), before the gate can queue a request. The gate sits
     * under the bridge
     * because it reads the delivery values the bridge restores on the streaming path, and under the
     * meters so a gated call is still counted and traced as the call the model made, even though it does
     * not run. {@code readFile} has a {@link RereadGuardToolExecutor} directly around its default executor, so the file
     * is read and every other rule applies before a pointer can replace the text. Tools an external contributor supplies go
     * through the same gate and quarantine, and an approved
     * call is resumed by asking the contributors again for the executor of that name. The quarantine sits under the gate so
     * that a call the owner
     * refused, or that is still waiting, never counts as the tool failing, and a quarantined tool is
     * left out of the catalog here, on every turn, rather than rejected when the model calls it. A tool
     * the permission matrix denies is left out the same way, including the tools an external contributor
     * supplies; {@code ask} is enforced by the gate for both kinds. So is every tool of a {@link ConditionalTool}
     * bean that cannot work now.
     *
     * <p>
     * The catalog has one order, by name, with the contributed tools after the extensions' own: the tool list is
     * part of the prefix a provider caches, neither CDI nor reflection promises an order, and an MCP server that
     * comes and goes must not move the tools that stay. The tools of a {@link Toolkit} the model opened come last, in
     * the order it opened them, which is where a round of the turn that opened them adds them. The tools of
     * {@link FollowUpTools} come right before them, once there is something to follow up on.
     */
    @Override
    public ToolProviderResult provideTools(ToolProviderRequest request) {
        ToolProviderResult.Builder builder = ToolProviderResult.builder();
        Set<String> names = new HashSet<>();
        List<OfferedTool> own = new ArrayList<>();
        List<OfferedTool> contributed = new ArrayList<>();
        List<OfferedTool> followingUp = new ArrayList<>();
        String conversation = followUpsWait(request) ? String.valueOf(request.chatMemoryId()) : null;
        Set<String> used = conversation == null ? Set.of() : usedIn(request.messages());
        boolean kitted = toolkits != null && toolkits.applyTo(request);
        Map<String, List<OfferedTool>> opened = new LinkedHashMap<>();
        SortedMap<String, SortedSet<String>> available = new TreeMap<>();
        if (kitted) {
            Toolkits.openIn(request.messages()).forEach(kit -> opened.put(kit, new ArrayList<>()));
        }
        if (!extensionTools.isUnsatisfied()) {
            for (Object proxy : extensionTools) {
                Object tool = ClientProxy.unwrap(proxy);
                if (tool instanceof ConditionalTool conditional && !conditional.isUsable()) {
                    continue;
                }
                Class<?> beanClass = resolveBeanClass(tool);
                List<DeclaredTool> declared = DECLARED.get(beanClass);
                Toolkit kit = kitted ? beanClass.getAnnotation(Toolkit.class) : null;
                List<OfferedTool> group = kit == null ? own : opened.get(kit.name());
                FollowUpTools bean = conversation != null && tool instanceof FollowUpTools followUps ? followUps : null;
                boolean known = declared.stream().map(DeclaredTool::name).anyMatch(used::contains);
                for (DeclaredTool entry : declared) {
                    ToolSpecification spec = entry.spec();
                    if (quarantine != null && quarantine.isQuarantined(spec.name())) {
                        continue;
                    }
                    if (isDenied(spec.name()) || isWithheld(spec.name())) {
                        continue;
                    }
                    if (kit != null) {
                        available.computeIfAbsent(kit.name(), name -> new TreeSet<>()).add(kit.description());
                    }
                    if (group == null) {
                        continue;
                    }
                    boolean followUp = bean != null && bean.followUps().contains(spec.name());
                    if (followUp && !known && !bean.hasSubject(spec.name(), conversation)) {
                        continue;
                    }
                    List<OfferedTool> target = followUp ? followingUp : group;
                    QlawTool declaration = beanClass.getAnnotation(QlawTool.class);
                    boolean capture = declaration == null || declaration.capturePayload();
                    ToolExecutor invoker = guardRereads(tool, spec.name(), new DefaultToolExecutor(tool, entry.method()));
                    target.add(offered(names, spec, gated(spec.name(), invoker), capture));
                    Log.debugf("Registered extension tool: %s from %s", spec.name(), beanClass.getSimpleName());
                }
            }
        }
        if (!contributors.isUnsatisfied()) {
            for (QlawToolContributor contributor : contributors) {
                ToolProviderResult contribution;
                try {
                    contribution = contributor.provideTools(request);
                } catch (RuntimeException e) {
                    Log.warnf("Tool contribution unavailable (%s)", e.getClass().getSimpleName());
                    continue;
                }
                contribution.tools().forEach((spec, executor) -> {
                    if (isDenied(spec.name()) || isWithheld(spec.name())) {
                        return;
                    }
                    if (quarantine != null && quarantine.isQuarantined(spec.name())) {
                        return;
                    }
                    contributed.add(offered(names, spec, gated(spec.name(), executor), false));
                });
            }
        }
        addSorted(builder, withOpener(own, available));
        addSorted(builder, contributed);
        addSorted(builder, followingUp);
        opened.values().forEach(tools -> addSorted(builder, tools));
        return builder.build();
    }

    /** The opening tool names the toolkits there are, and is left out when there is none to open. */
    private static List<OfferedTool> withOpener(List<OfferedTool> own, SortedMap<String, SortedSet<String>> kits) {
        return own.stream().filter(tool -> !kits.isEmpty() || !isOpener(tool))
                .map(tool -> isOpener(tool) ? tool.describedWith(" Toolkits: " + Toolkits.describe(kits) + ".") : tool)
                .toList();
    }

    private static boolean isOpener(OfferedTool tool) {
        return OpenToolkitTool.NAME.equals(tool.spec().name());
    }

    /**
     * A round of a turn sees the tools of the kits opened in the rounds before it, and those that act on what these
     * rounds made. A crew worker does not: its grant is read from the thread that starts the turn, and a later round
     * may run on another one.
     */
    @Override
    public boolean isDynamic() {
        return toolkits != null && (toolkits.applyToThisTurn()
                || !config.toolSearch().enabled() && !ConversationId.isCrew(delivery.memoryId()));
    }

    /**
     * The tools whose results are in the conversation. A model repeats the names it reads there, and a messaging turn
     * ends with an error on a tool it was not given, so a bean the conversation has used keeps all its tools.
     */
    private static Set<String> usedIn(List<ChatMessage> messages) {
        if (messages == null) {
            return Set.of();
        }
        return messages.stream().filter(ToolExecutionResultMessage.class::isInstance)
                .map(message -> ((ToolExecutionResultMessage) message).toolName()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /** A listing with no request and a crew worker, whose tools are fixed, get every tool; a search finds them itself. */
    private boolean followUpsWait(ToolProviderRequest request) {
        return request != null && config != null && !config.toolSearch().enabled()
                && !(request.chatMemoryId() instanceof String id && ConversationId.isCrew(id));
    }

    private record DeclaredTool(ToolSpecification spec, Method method) {

        String name() {
            return spec.name();
        }
    }

    private record OfferedTool(ToolSpecification spec, ToolExecutor executor) {

        OfferedTool describedWith(String more) {
            return new OfferedTool(spec.toBuilder().description(spec.description() + more).build(), executor);
        }
    }

    private static void addSorted(ToolProviderResult.Builder builder, List<OfferedTool> tools) {
        tools.stream().sorted(Comparator.comparing((OfferedTool tool) -> tool.spec().name()))
                .forEach(tool -> builder.add(tool.spec(), tool.executor()));
    }

    private boolean isWithheld(String toolName) {
        if (availability == null || availability.isUnsatisfied()) {
            return false;
        }
        for (ToolAvailability rule : availability) {
            if (!rule.isOffered(toolName)) {
                return true;
            }
        }
        return false;
    }

    private ToolExecutor gated(String name, ToolExecutor invoker) {
        ToolExecutor watched = quarantine == null ? invoker : new QuarantineToolExecutor(name, invoker, quarantine);
        ApprovalToolExecutor.CallHold hold = addresses == null ? ApprovalToolExecutor.CallHold.NONE : addresses::holds;
        return new ApprovalToolExecutor(name, watched, approvalPolicy::requires, hold, approvals, delivery);
    }

    private ToolExecutor guardRereads(Object tool, String name, ToolExecutor invoker) {
        return rereads != null && rereads.enabled() && tool instanceof FileTool && name.equals(FileTool.READ_FILE)
                ? new RereadGuardToolExecutor(invoker, rereads)
                : invoker;
    }

    private boolean isDenied(String toolName) {
        return permissions != null && permissions.levelOf(toolName) == PermissionLevel.DENY;
    }

    private OfferedTool offered(Set<String> names, ToolSpecification spec, ToolExecutor executor,
            boolean capturePayload) {
        if (!names.add(spec.name())) {
            throw new IllegalStateException("Duplicate tool name: " + spec.name());
        }
        ToolExecutor noted = wrapNotes(executor);
        ToolExecutor bridged = new ContextBridgingToolExecutor(new VetoableToolExecutor(noted, vetoes, delivery),
                streamedTools);
        return new OfferedTool(spec,
                traced(spec.name(), new MeteredToolExecutor(spec.name(), bridged, meters, redactor), capturePayload));
    }

    private ToolExecutor wrapNotes(ToolExecutor executor) {
        if (noteDelivery == null || noteDelivery.isUnsatisfied()) {
            return executor;
        }
        return new CrewNoteToolExecutor(executor, delivery, noteDelivery.get());
    }

    @Override
    public Optional<ToolExecutor> unguardedExecutor(String toolName) {
        return extensionExecutor(toolName).or(() -> contributedExecutor(toolName));
    }

    private Optional<ToolExecutor> extensionExecutor(String toolName) {
        if (extensionTools.isUnsatisfied()) {
            return Optional.empty();
        }
        for (Object proxy : extensionTools) {
            Object tool = ClientProxy.unwrap(proxy);
            Class<?> beanClass = resolveBeanClass(tool);
            for (DeclaredTool declared : DECLARED.get(beanClass)) {
                if (declared.name().equals(toolName)) {
                    return Optional.of(new DefaultToolExecutor(tool, declared.method()));
                }
            }
        }
        return Optional.empty();
    }

    private Optional<ToolExecutor> contributedExecutor(String toolName) {
        if (contributors.isUnsatisfied()) {
            return Optional.empty();
        }
        for (QlawToolContributor contributor : contributors) {
            try {
                for (var tool : contributor.provideTools(null).tools().entrySet()) {
                    if (tool.getKey().name().equals(toolName)) {
                        return Optional.of(tool.getValue());
                    }
                }
            } catch (RuntimeException e) {
                Log.warnf("Tool contribution unavailable (%s)", e.getClass().getSimpleName());
            }
        }
        return Optional.empty();
    }

    /**
     * Wraps the executor in a span when a tracer exists, which is exactly when the
     * {@code observability} capability is selected. The argument and result switches are upstream's
     * own for local tools. External contributions never capture payloads, even when those switches
     * are enabled.
     */
    private ToolExecutor traced(String name, ToolExecutor executor, boolean capturePayload) {
        if (!tracer.isResolvable()) {
            return executor;
        }
        return new TracedToolExecutor(name, executor, tracer.get(),
                capturePayload && includeToolArguments, capturePayload && includeToolResult);
    }

    static Class<?> resolveBeanClass(Object tool) {
        Class<?> clazz = tool.getClass();
        while (clazz.getName().contains("_Subclass")) {
            clazz = clazz.getSuperclass();
        }
        return clazz;
    }

    private static Method findToolMethod(Class<?> beanClass, ToolSpecification spec) {
        return Arrays.stream(beanClass.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Tool.class))
                .filter(m -> {
                    Tool t = m.getAnnotation(Tool.class);
                    String name = t.name().isBlank() ? m.getName() : t.name();
                    return spec.name().equals(name);
                })
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No @Tool method found matching specification: " + spec.name()));
    }
}
