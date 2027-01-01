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
import dev.omatheusmesmo.qlawkus.approval.ApprovedToolExecutors;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.ToolPermissions;
import dev.omatheusmesmo.qlawkus.plan.PlanToolExecutors;
import dev.omatheusmesmo.qlawkus.tool.quarantine.ToolQuarantine;
import io.quarkus.arc.ClientProxy;
import io.quarkus.logging.Log;

@ApplicationScoped
public class QlawToolProvider implements ToolProvider, ApprovedToolExecutors, PlanToolExecutors {

    /** The tools of each bean class, read by reflection once: the catalog is built again on every round of a turn. */
    private static final ClassValue<List<DeclaredTool>> DECLARED = new ClassValue<>() {
        @Override
        protected List<DeclaredTool> computeValue(Class<?> beanClass) {
            return ToolSpecifications.toolSpecificationsFrom(beanClass).stream()
                    .map(spec -> new DeclaredTool(spec, findToolMethod(beanClass, spec))).toList();
        }
    };

    private final Instance<Object> extensionTools;
    private final Instance<QlawToolContributor> contributors;
    private final Instance<ToolAvailability> availability;
    private final ToolQuarantine quarantine;
    private final ToolPermissions permissions;
    private final AgentDeliveryContext delivery;
    private final Toolkits toolkits;
    private final AgentConfig config;
    private final GuardedToolExecutors executors;

    @Inject
    public QlawToolProvider(@QlawTool Instance<Object> extensionTools, Instance<QlawToolContributor> contributors,
            Instance<ToolAvailability> availability, ToolQuarantine quarantine, ToolPermissions permissions,
            AgentDeliveryContext delivery, Toolkits toolkits, AgentConfig config, GuardedToolExecutors executors) {
        this.extensionTools = extensionTools;
        this.contributors = contributors;
        this.availability = availability;
        this.quarantine = quarantine;
        this.permissions = permissions;
        this.delivery = delivery;
        this.toolkits = toolkits;
        this.config = config;
        this.executors = executors;
    }

    /**
     * The tools of this round, each with its rules around it ({@link GuardedToolExecutors}). A quarantined tool is left
     * out of the catalog here, on every turn, rather than rejected when the model calls it. A tool the permission matrix
     * denies is left out the same way, including the tools an external contributor supplies. So is every tool of a
     * {@link ConditionalTool} bean that cannot work now.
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
                    ToolExecutor invoker = executors.withoutRereads(tool, spec.name(),
                            new DefaultToolExecutor(tool, entry.method()));
                    target.add(offered(names, spec, invoker, capture));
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
                    contributed.add(offered(names, spec, executor, false));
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

    private boolean isDenied(String toolName) {
        return permissions != null && permissions.levelOf(toolName) == PermissionLevel.DENY;
    }

    private OfferedTool offered(Set<String> names, ToolSpecification spec, ToolExecutor executor,
            boolean capturePayload) {
        if (!names.add(spec.name())) {
            throw new IllegalStateException("Duplicate tool name: " + spec.name());
        }
        return new OfferedTool(spec, executors.guarded(spec.name(), executor, capturePayload));
    }

    @Override
    public Optional<ToolExecutor> unguardedExecutor(String toolName) {
        return extensionExecutor(toolName).or(() -> contributedExecutor(toolName));
    }

    @Override
    public Optional<ToolExecutor> guardedExecutor(String toolName) {
        return extensionGuardedExecutor(toolName).or(() -> contributedGuardedExecutor(toolName));
    }

    private Optional<ToolExecutor> extensionGuardedExecutor(String toolName) {
        if (extensionTools.isUnsatisfied()) {
            return Optional.empty();
        }
        for (Object proxy : extensionTools) {
            Object tool = ClientProxy.unwrap(proxy);
            Class<?> beanClass = resolveBeanClass(tool);
            for (DeclaredTool declared : DECLARED.get(beanClass)) {
                if (declared.name().equals(toolName)) {
                    QlawTool declaration = beanClass.getAnnotation(QlawTool.class);
                    boolean capture = declaration == null || declaration.capturePayload();
                    ToolExecutor invoker = executors.withoutRereads(tool, toolName,
                            new DefaultToolExecutor(tool, declared.method()));
                    return Optional.of(executors.guarded(toolName, invoker, capture));
                }
            }
        }
        return Optional.empty();
    }

    private Optional<ToolExecutor> contributedGuardedExecutor(String toolName) {
        return contributedExecutor(toolName).map(executor -> executors.guarded(toolName, executor, false));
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
