package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Coordinates lifecycle and execution of reusable {@link CrewTemplate} plans. Model proposals always save
 * an unconfirmed draft and request owner confirmation via {@link ApprovalGate}; only the authenticated owner
 * (via REST/console or approving the {@link CrewTemplateAction}) can confirm a template.
 */
@ApplicationScoped
public class CrewTemplateService {

    static final int MAX_TEMPLATES = 64;
    static final int MAX_PLACEHOLDERS = 16;
    static final int MAX_PLACEHOLDER_VALUE = 200;
    private static final String SHIPPED_READ_ONLY = "A shipped crew template is read only. Copy it to make changes.";
    private static final Pattern PLACEHOLDER_NAME = Pattern.compile("[a-z][a-z0-9_-]{0,31}");

    private final CrewTemplateStore store;
    private final CrewService crews;
    private final SpecialistCatalog catalog;
    private final ToolAccessRegistry toolAccess;
    private final SpecialistsConfig config;
    private final SecretRedactor redactor;
    private final ApprovalGate approvals;
    private final Clock clock;
    private final ShippedCrewTemplates shipped;
    private final ObjectMapper json = JsonMapper.builder().build();

    @Inject
    CrewTemplateService(CrewTemplateStore store, CrewService crews, SpecialistCatalog catalog,
            ToolAccessRegistry toolAccess, SpecialistsConfig config, SecretRedactor redactor, ApprovalGate approvals,
            ShippedCrewTemplates shipped) {
        this(store, crews, catalog, config, redactor, approvals, Clock.systemUTC(), toolAccess, shipped);
    }

    CrewTemplateService(CrewTemplateStore store, CrewService crews, SpecialistsConfig config, SecretRedactor redactor,
            ApprovalGate approvals, Clock clock) {
        this(store, crews, null, config, redactor, approvals, clock, null, ShippedCrewTemplates.EMPTY);
    }

    CrewTemplateService(CrewTemplateStore store, CrewService crews, SpecialistCatalog catalog,
            SpecialistsConfig config, SecretRedactor redactor, ApprovalGate approvals, Clock clock) {
        this(store, crews, catalog, config, redactor, approvals, clock, null, ShippedCrewTemplates.EMPTY);
    }

    CrewTemplateService(CrewTemplateStore store, CrewService crews, SpecialistCatalog catalog,
            SpecialistsConfig config, SecretRedactor redactor, ApprovalGate approvals, Clock clock,
            ShippedCrewTemplates shipped) {
        this(store, crews, catalog, config, redactor, approvals, clock, null, shipped);
    }

    CrewTemplateService(CrewTemplateStore store, CrewService crews, SpecialistCatalog catalog,
            SpecialistsConfig config, SecretRedactor redactor, ApprovalGate approvals, Clock clock,
            ToolAccessRegistry toolAccess) {
        this(store, crews, catalog, config, redactor, approvals, clock, toolAccess, ShippedCrewTemplates.EMPTY);
    }

    CrewTemplateService(CrewTemplateStore store, CrewService crews, SpecialistCatalog catalog,
            SpecialistsConfig config, SecretRedactor redactor, ApprovalGate approvals, Clock clock,
            ToolAccessRegistry toolAccess, ShippedCrewTemplates shipped) {
        this.store = store;
        this.crews = crews;
        this.catalog = catalog;
        this.toolAccess = toolAccess;
        this.config = config;
        this.redactor = redactor;
        this.approvals = approvals;
        this.clock = clock;
        this.shipped = shipped == null ? ShippedCrewTemplates.EMPTY : shipped;
    }

    boolean hasTemplates() {
        return store.hasTemplates() || (config.shipped().enabled() && !shipped.all().isEmpty());
    }

    Budget budget() {
        SpecialistsConfig.CrewSettings settings = config.crew();
        return new Budget(settings.maxToolCalls(), settings.workerTimeout(), settings.maxDuration(),
                settings.contextTokens());
    }

    public synchronized List<CrewTemplate> list() {
        return List.copyOf(merged(store.loadMap()).values());
    }

    synchronized List<CrewTemplateView> views() {
        Map<String, CrewTemplate> owned = store.loadMap();
        return merged(owned).values().stream()
                .map(template -> CrewTemplateView.of(template, originOf(template.id(), owned)))
                .toList();
    }

    public synchronized CrewTemplate get(String id) {
        return Optional.ofNullable(merged(store.loadMap()).get(id))
                .orElseThrow(() -> new SpecialistProblem(404, "That crew template does not exist."));
    }

    synchronized CrewTemplateView view(String id) {
        Map<String, CrewTemplate> owned = store.loadMap();
        CrewTemplate template = merged(owned).get(id);
        if (template == null) {
            throw new SpecialistProblem(404, "That crew template does not exist.");
        }
        return CrewTemplateView.of(template, originOf(id, owned));
    }

    List<SpecialistsConfig.Tier> models() {
        return config.allowedModels().stream().distinct().toList();
    }

    public synchronized CrewTemplate create(TemplateInput input) {
        boolean confirmed = input == null || input.confirmed() == null || input.confirmed();
        boolean unattended = input != null && Boolean.TRUE.equals(input.unattended());
        CrewTemplate draft = validateAndBuild(input, confirmed, unattended, null);
        Map<String, CrewTemplate> templates = store.loadMap();
        if (merged(templates).containsKey(draft.id())) {
            throw new SpecialistProblem(409, "That crew template id already exists.");
        }
        if (templates.size() >= MAX_TEMPLATES) {
            throw new SpecialistProblem(409, "The catalog holds at most " + MAX_TEMPLATES + " crew templates.");
        }
        templates.put(draft.id(), draft);
        store.saveAll(templates.values());
        return draft;
    }

    public synchronized CrewTemplate update(String id, TemplateInput input) {
        if (input == null || id == null || !id.equals(input.id())) {
            throw SpecialistProblem.invalid("The crew template id must match the URL.");
        }
        Map<String, CrewTemplate> templates = store.loadMap();
        CrewTemplate existing = templates.get(id);
        if (existing == null) {
            if (offered(id).isPresent()) {
                throw new SpecialistProblem(409, SHIPPED_READ_ONLY);
            }
            throw new SpecialistProblem(404, "That crew template does not exist.");
        }
        boolean confirmed = input.confirmed() == null ? existing.confirmed() : input.confirmed();
        boolean unattended = input.unattended() == null ? existing.unattended() : input.unattended();
        CrewTemplate updated = validateAndBuild(input, confirmed, unattended, existing);
        templates.put(id, updated);
        store.saveAll(templates.values());
        return updated;
    }

    public synchronized CrewTemplate confirm(String id) {
        Map<String, CrewTemplate> templates = store.loadMap();
        CrewTemplate existing = templates.get(id);
        if (existing == null) {
            if (offered(id).isPresent()) {
                throw new SpecialistProblem(409, SHIPPED_READ_ONLY);
            }
            throw new SpecialistProblem(404, "That crew template does not exist.");
        }
        if (existing.confirmed()) {
            return existing;
        }
        CrewTemplate confirmed = existing.confirm(clock.instant());
        templates.put(id, confirmed);
        store.saveAll(templates.values());
        return confirmed;
    }

    public synchronized void delete(String id) {
        Map<String, CrewTemplate> templates = store.loadMap();
        if (templates.remove(id) == null) {
            if (offered(id).isPresent()) {
                throw new SpecialistProblem(409, SHIPPED_READ_ONLY);
            }
            throw new SpecialistProblem(404, "That crew template does not exist.");
        }
        store.saveAll(templates.values());
    }

    synchronized ProposalOutcome propose(String id, String title, List<CrewTask> tasks, List<String> placeholders,
            AgentDeliveryContext.Snapshot origin) {
        if (!config.crew().enabled()) {
            throw new SpecialistProblem(409, "Crews are turned off.");
        }
        List<TaskInput> taskInputs = tasks == null ? List.of()
                : tasks.stream()
                        .map(task -> task == null ? null
                                : new TaskInput(task.name(), task.brief(), task.access(), task.tools(), task.model(),
                                        task.after(), task.requiresSuccess(), task.worktree(), task.specialist()))
                        .toList();
        CrewTemplate draft = validateAndBuild(new TemplateInput(id, title, taskInputs, placeholders, false, false),
                false, false, null);
        Map<String, CrewTemplate> templates = store.loadMap();
        if (merged(templates).containsKey(draft.id())) {
            throw new SpecialistProblem(409, "That crew template id already exists.");
        }
        if (templates.size() >= MAX_TEMPLATES) {
            throw new SpecialistProblem(409, "The catalog holds at most " + MAX_TEMPLATES + " crew templates.");
        }
        ObjectNode arguments = json.createObjectNode();
        arguments.put("templateId", draft.id());
        arguments.put("digest", draft.digest());
        String preview = previewOf(draft);
        Optional<String> requestId = approvals.requestOwnerAction(CrewTemplateAction.ACTION_NAME,
                json.writeValueAsString(arguments), preview, origin);
        if (requestId.isEmpty()) {
            throw new SpecialistProblem(409, "Too many approval requests are already waiting for the owner.");
        }
        templates.put(draft.id(), draft);
        store.saveAll(templates.values());
        return new ProposalOutcome(draft, requestId.get());
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    synchronized String confirmProposed(ApprovalRequest request) {
        JsonNode arguments;
        try {
            arguments = json.readTree(request.arguments());
        } catch (RuntimeException failure) {
            throw new IllegalStateException("the stored crew template proposal cannot be read");
        }
        String templateId = text(arguments, "templateId");
        String digest = text(arguments, "digest");
        if (templateId == null || digest == null) {
            throw new IllegalStateException("the stored crew template proposal is incomplete");
        }
        Map<String, CrewTemplate> templates = store.loadMap();
        CrewTemplate existing = templates.get(templateId);
        if (existing == null) {
            throw new IllegalStateException("template '" + templateId + "' no longer exists");
        }
        if (existing.confirmed()) {
            throw new IllegalStateException("template '" + templateId + "' is already confirmed");
        }
        if (!existing.digest().equals(digest)) {
            throw new IllegalStateException(
                    "template '" + templateId + "' changed after this approval was requested; ask again");
        }
        CrewTemplate confirmed = existing.confirm(clock.instant());
        templates.put(templateId, confirmed);
        store.saveAll(templates.values());
        return "Confirmed crew template " + confirmed.id() + " (\"" + confirmed.title() + "\").";
    }

    Crew run(String id, Map<String, String> values, CrewOrigin origin, String request) {
        return run(id, values, origin, request, false);
    }

    void validateForSchedule(String id, Map<String, String> values) {
        if (!config.crew().enabled()) {
            throw new SpecialistProblem(409, "Crews are turned off.");
        }
        CrewTemplate template;
        synchronized (this) {
            template = Optional.ofNullable(merged(store.loadMap()).get(id))
                    .orElseThrow(() -> new SpecialistProblem(404, "That crew template does not exist."));
        }
        if (!template.confirmed()) {
            throw new SpecialistProblem(409,
                    "Crew template '" + id + "' is an unconfirmed draft. The owner must confirm it before it can run.");
        }
        validatePlaceholderValues(template, values);
    }

    /**
     * Shows a template as a run would see it, without starting anything. With no values the inputs stay
     * unresolved; with values they pass the same checks as a run and come back as the exact inputs block every
     * worker's brief would end with.
     */
    Preview preview(String id, Map<String, String> values) {
        CrewTemplate template = get(id);
        boolean isShipped = view(id).origin() == CrewTemplateView.Origin.SHIPPED;
        if (values == null || values.isEmpty()) {
            return new Preview(template, isShipped, Optional.empty());
        }
        Map<String, String> cleanValues = validatePlaceholderValues(template, values);
        return new Preview(template, isShipped,
                Optional.of(CrewResultFrame.inputsBlock(template.placeholders(), cleanValues)));
    }

    Crew run(String id, Map<String, String> values, CrewOrigin origin, String request, boolean requireUnattended) {
        CrewTemplate template;
        synchronized (this) {
            template = Optional.ofNullable(merged(store.loadMap()).get(id))
                    .orElseThrow(() -> new SpecialistProblem(404, "That crew template does not exist."));
        }
        if (!template.confirmed()) {
            throw new SpecialistProblem(409,
                    "Crew template '" + id + "' is an unconfirmed draft. The owner must confirm it before it can run.");
        }
        if (requireUnattended && !template.unattended()) {
            throw new SpecialistProblem(409,
                    "Crew template '" + id
                            + "' is not marked for unattended runs. Enable Unattended on it in the console before running it from the heartbeat.");
        }
        Map<String, String> cleanValues = validatePlaceholderValues(template, values);
        String inputsFrame = CrewResultFrame.inputsBlock(template.placeholders(), cleanValues);
        List<CrewTask> tasks = template.tasks().stream().map(CrewTemplateTask::toCrewTask).toList();
        return crews.startFromTemplate(template.title(), tasks, inputsFrame, origin, request);
    }

    private Map<String, String> validatePlaceholderValues(CrewTemplate template, Map<String, String> values) {
        Map<String, String> provided = values == null ? Map.of() : values;
        Set<String> declared = Set.copyOf(template.placeholders());
        for (Map.Entry<String, String> entry : provided.entrySet()) {
            if (entry.getKey() == null || !declared.contains(entry.getKey())) {
                throw SpecialistProblem.invalid(
                        "Unknown placeholder '" + entry.getKey() + "' for template '" + template.id() + "'.");
            }
        }
        for (String placeholder : template.placeholders()) {
            String raw = provided.get(placeholder);
            if (raw == null || raw.isBlank()) {
                throw SpecialistProblem.invalid("Missing value for placeholder '" + placeholder + "'.");
            }
            if (raw.length() > MAX_PLACEHOLDER_VALUE) {
                throw SpecialistProblem.invalid(
                        "Placeholder '" + placeholder + "' exceeds " + MAX_PLACEHOLDER_VALUE + " characters.");
            }
            if (CrewService.looksSecret(raw, redactor::redact)) {
                throw SpecialistProblem.invalid("Placeholder values must not contain credentials.");
            }
        }
        return provided;
    }

    private CrewTemplate validateAndBuild(TemplateInput input, boolean confirmed, boolean unattended,
            CrewTemplate existing) {
        if (input == null || !SpecialistDefinition.validId(input.id())) {
            throw SpecialistProblem.invalid("Template id must match [a-z][a-z0-9-]{0,31}.");
        }
        List<CrewTask> crewTasks = input.tasks() == null ? List.of()
                : input.tasks().stream()
                        .map(task -> task == null ? null
                                : new CrewTask(task.name(), task.brief(), task.access(), task.tools(), task.model(),
                                        task.after(), task.requiresSuccess(), null, task.worktree(), task.specialist()))
                        .toList();
        List<SpecialistsConfig.Tier> permitted = models();
        CrewService.validatePlan(input.title(), crewTasks, config.crew().maxWorkers(), config.crew().maxDepth(), permitted,
                redactor::redact);
        List<String> placeholders = validatePlaceholders(input.placeholders());
        List<CrewTemplateTask> storedTasks = crewTasks.stream()
                .map(task -> {
                    CrewService.ResolvedRole resolved = CrewService.resolveTaskRole(task, catalog, permitted,
                            toolAccess);
                    CrewGrant grant = resolved.grant(task);
                    return new CrewTemplateTask(task.name(), task.brief().strip(), grant.access(), grant.tools(),
                            resolved.model(), CrewService.afterOf(task), task.requiresSuccess(), task.worktree(),
                            resolved.specialist());
                })
                .toList();
        Instant now = clock.instant();
        Instant createdAt = existing == null || existing.createdAt() == null ? now : existing.createdAt();
        Instant confirmedAt = !confirmed ? null
                : existing != null && existing.confirmed() && existing.confirmedAt() != null ? existing.confirmedAt()
                        : now;
        return new CrewTemplate(input.id(), input.title().strip(), storedTasks, placeholders, confirmed, unattended,
                createdAt, now, confirmedAt);
    }

    static List<String> validatePlaceholders(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > MAX_PLACEHOLDERS) {
            throw SpecialistProblem.invalid("A template declares at most " + MAX_PLACEHOLDERS + " placeholders.");
        }
        List<String> cleaned = new ArrayList<>(raw.size());
        Set<String> seen = new HashSet<>();
        for (String item : raw) {
            String value = item == null ? "" : item.strip();
            if (!PLACEHOLDER_NAME.matcher(value).matches()) {
                throw SpecialistProblem.invalid("Each placeholder name must match " + PLACEHOLDER_NAME.pattern() + ".");
            }
            if (!seen.add(value)) {
                throw SpecialistProblem.invalid("Placeholder names must be unique.");
            }
            cleaned.add(value);
        }
        return List.copyOf(cleaned);
    }

    private static String previewOf(CrewTemplate template) {
        String tasks = template.tasks().stream()
                .map(task -> task.name() + ":" + task.access().word()
                        + (task.worktree() == null ? "" : " in a worktree of " + task.worktree()))
                .collect(Collectors.joining(", "));
        return "Crew template " + template.id() + " (\"" + template.title() + "\": " + tasks + ")";
    }

    private Optional<ShippedCrewTemplate> offered(String id) {
        return config.shipped().enabled() ? shipped.find(id) : Optional.empty();
    }

    private CrewTemplateView.Origin originOf(String id, Map<String, CrewTemplate> owned) {
        return !owned.containsKey(id) && offered(id).isPresent()
                ? CrewTemplateView.Origin.SHIPPED
                : CrewTemplateView.Origin.OWNER;
    }

    private Map<String, CrewTemplate> merged(Map<String, CrewTemplate> owned) {
        Map<String, CrewTemplate> all = new TreeMap<>();
        if (config.shipped().enabled()) {
            shipped.all().forEach(template -> all.put(template.id(), template.toCrewTemplate()));
        }
        all.putAll(owned);
        return all;
    }

    record ProposalOutcome(CrewTemplate template, String requestId) {
    }

    record Preview(CrewTemplate template, boolean shipped, Optional<String> inputs) {
    }

    record Budget(int maxToolCalls, Duration workerTimeout, Duration maxDuration, int contextTokens) {
    }

    public record TemplateInput(String id, String title, List<TaskInput> tasks, List<String> placeholders,
            Boolean confirmed, Boolean unattended) {

        public TemplateInput(String id, String title, List<TaskInput> tasks, List<String> placeholders,
                Boolean confirmed) {
            this(id, title, tasks, placeholders, confirmed, null);
        }
    }

    public record TaskInput(String name, String brief, String access, List<String> tools, String model,
            List<String> after, boolean requiresSuccess, String worktree, String specialist) {

        public TaskInput(String name, String brief, String access, List<String> tools, String model,
                List<String> after, boolean requiresSuccess, String worktree) {
            this(name, brief, access, tools, model, after, requiresSuccess, worktree, null);
        }

        public TaskInput(String name, String brief, String access, List<String> tools, String model,
                List<String> after, boolean requiresSuccess) {
            this(name, brief, access, tools, model, after, requiresSuccess, null, null);
        }
    }
}
