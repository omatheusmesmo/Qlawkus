package dev.omatheusmesmo.qlawkus.tool;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.StreamedToolContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalPolicy;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalToolExecutor;
import dev.omatheusmesmo.qlawkus.approval.ApprovedToolExecutors;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.MeteredToolExecutor;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import dev.omatheusmesmo.qlawkus.permission.ToolPermissions;
import dev.omatheusmesmo.qlawkus.tool.quarantine.QuarantineToolExecutor;
import dev.omatheusmesmo.qlawkus.tool.quarantine.ToolQuarantine;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tracing.TracedToolExecutor;
import io.opentelemetry.api.trace.Tracer;
import io.quarkus.arc.ClientProxy;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class QlawToolProvider implements ToolProvider, ApprovedToolExecutors {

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
    AgentMeters meters;

    @Inject
    StreamedToolContext streamedTools;

    @Inject
    SecretRedactor redactor;

    @Inject
    ToolQuarantine quarantine;

    @Inject
    ToolPermissions permissions;

    @Inject
    ApprovalGate approvals;

    @Inject
    ApprovalPolicy approvalPolicy;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    Instance<Tracer> tracer;

    @ConfigProperty(name = "quarkus.langchain4j.tracing.include-tool-arguments", defaultValue = "false")
    boolean includeToolArguments;

    @ConfigProperty(name = "quarkus.langchain4j.tracing.include-tool-result", defaultValue = "false")
    boolean includeToolResult;

    /**
     * The chain for each {@code @QlawTool} tool is
     * {@code Traced(Metered(ContextBridging(Veto(ApprovalGate(Quarantine(Default))))))}. The veto refuses every
     * call of a conversation whose work is over (a cancelled crew worker), before the gate can queue a request. The gate sits under the bridge
     * because it reads the delivery values the bridge restores on the streaming path, and under the
     * meters so a gated call is still counted and traced as the call the model made, even though it does
     * not run. Tools an external contributor supplies are not gated: the resume path can only rebuild a
     * {@code @QlawTool} executor by name. The quarantine sits under the gate so that a call the owner
     * refused, or that is still waiting, never counts as the tool failing, and a quarantined tool is
     * left out of the catalog here, on every turn, rather than rejected when the model calls it. A tool
     * the permission matrix denies is left out the same way, including the tools an external contributor
     * supplies; {@code ask} is enforced by the gate for {@code @QlawTool} tools only, as for every other
     * approval. Inside a crew worker a contributed tool the matrix or the approval list says must wait is
     * refused when called, since nothing could resume it.
     */
    @Override
    public ToolProviderResult provideTools(ToolProviderRequest request) {
        ToolProviderResult.Builder builder = ToolProviderResult.builder();
        Set<String> names = new HashSet<>();
        if (!extensionTools.isUnsatisfied()) {
            for (Object proxy : extensionTools) {
                Object tool = ClientProxy.unwrap(proxy);
                Class<?> beanClass = resolveBeanClass(tool);
                List<ToolSpecification> specs = ToolSpecifications.toolSpecificationsFrom(beanClass);
                for (ToolSpecification spec : specs) {
                    if (quarantine != null && quarantine.isQuarantined(spec.name())) {
                        continue;
                    }
                    if (isDenied(spec.name()) || isWithheld(spec.name())) {
                        continue;
                    }
                    Method toolMethod = findToolMethod(beanClass, spec);
                    QlawTool declaration = beanClass.getAnnotation(QlawTool.class);
                    boolean capture = declaration == null || declaration.capturePayload();
                    ToolExecutor invoker = new DefaultToolExecutor(tool, toolMethod);
                    ToolExecutor watched = quarantine == null ? invoker
                            : new QuarantineToolExecutor(spec.name(), invoker, quarantine);
                    ToolExecutor gated = new ApprovalToolExecutor(spec.name(), watched,
                            approvalPolicy::requires, approvals, delivery);
                    add(builder, names, spec, gated, capture);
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
                    if (quarantine == null) {
                        add(builder, names, spec, unattended(spec.name(), executor), false);
                    } else if (!quarantine.isQuarantined(spec.name())) {
                        add(builder, names, spec, unattended(spec.name(),
                                new QuarantineToolExecutor(spec.name(), executor, quarantine)), false);
                    }
                });
            }
        }
        return builder.build();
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

    private ToolExecutor unattended(String toolName, ToolExecutor executor) {
        boolean unattended = delivery != null && ConversationId.isUnattended(delivery.memoryId());
        return unattended ? new WaitingContributedExecutor(toolName, executor, approvalPolicy) : executor;
    }

    private boolean isDenied(String toolName) {
        return permissions != null && permissions.levelOf(toolName) == PermissionLevel.DENY;
    }

    private void add(ToolProviderResult.Builder builder, Set<String> names, ToolSpecification spec,
            ToolExecutor executor, boolean capturePayload) {
        if (!names.add(spec.name())) {
            throw new IllegalStateException("Duplicate tool name: " + spec.name());
        }
        ToolExecutor bridged = new ContextBridgingToolExecutor(new VetoableToolExecutor(executor, vetoes, delivery),
                streamedTools);
        builder.add(spec, traced(spec.name(), new MeteredToolExecutor(spec.name(), bridged, meters, redactor), capturePayload));
    }

    @Override
    public Optional<ToolExecutor> unguardedExecutor(String toolName) {
        if (extensionTools.isUnsatisfied()) {
            return Optional.empty();
        }
        for (Object proxy : extensionTools) {
            Object tool = ClientProxy.unwrap(proxy);
            Class<?> beanClass = resolveBeanClass(tool);
            for (ToolSpecification spec : ToolSpecifications.toolSpecificationsFrom(beanClass)) {
                if (spec.name().equals(toolName)) {
                    return Optional.of(new DefaultToolExecutor(tool, findToolMethod(beanClass, spec)));
                }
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

    private Class<?> resolveBeanClass(Object tool) {
        Class<?> clazz = tool.getClass();
        while (clazz.getName().contains("_Subclass")) {
            clazz = clazz.getSuperclass();
        }
        return clazz;
    }

    private Method findToolMethod(Class<?> beanClass, ToolSpecification spec) {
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
