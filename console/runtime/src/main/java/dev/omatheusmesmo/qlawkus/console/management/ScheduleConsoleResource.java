package dev.omatheusmesmo.qlawkus.console.management;

import dev.omatheusmesmo.qlawkus.compose.RedeployHistoryService;
import dev.omatheusmesmo.qlawkus.console.ConsoleConfig;
import dev.omatheusmesmo.qlawkus.config.RuntimeToggleConfig;
import dev.omatheusmesmo.qlawkus.config.metadata.ConfigMetadataIndex;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskProviderAvailability;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;
import io.quarkus.security.Authenticated;
import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.config.ConfigValue;
import org.jboss.resteasy.reactive.RestForm;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The scheduling page: one row per background job. The effective cron and the previous/next fire
 * times come from the live {@link Scheduler}, looked up by the explicit {@code identity} each job
 * declares on its {@code @Scheduled}, so what the page shows is always what is really registered.
 * The registry below is static by necessity: nothing in the framework links a job to the config
 * property holding its cron, so that mapping cannot be derived from the config metadata index.
 *
 * <p>Cron is always {@code RUN_TIME} (the only phase {@code @Scheduled} can read), so editing it is
 * driven from the page by HTMX against the same {@code /api/admin/runtime-toggles} endpoint the
 * config editor uses; triggering a job now hits its existing {@code /api/admin/*} endpoint.
 *
 * <p>The last redeploy run sits next to the jobs, read-only: it is reported by the external redeploy
 * loop, so the page has nothing to trigger for it.
 */
@Path("/console/schedule")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ScheduleConsoleResource {
    record JobDescriptor(String identity, String label, String cronProperty, String triggerPath) {
    }

    static final List<JobDescriptor> JOBS = List.of(
            new JobDescriptor("memory-review", "Memory review (dedup facts)",
                    "qlawkus.memory-review.cron", "/api/admin/memory/review"),
            new JobDescriptor("memory-curation", "Memory curation (fold into profile)",
                    "qlawkus.memory-curation.cron", "/api/admin/memory/curate"),
            new JobDescriptor("episodic-consolidator", "Episodic consolidation (daily journal)",
                    "qlawkus.consolidator.cron", "/api/admin/memory/consolidate"),
            new JobDescriptor("skill-curation", "Skill curation (dedup skills)",
                    "qlawkus.skills.curation.cron", "/api/admin/skills/curate"),
            new JobDescriptor("skill-lifecycle", "Skill lifecycle (stale/archive sweep)",
                    "qlawkus.skills.lifecycle.cron", "/api/admin/skills/lifecycle")
    );

    private final Template scheduleTemplate;
    private final Scheduler scheduler;
    private final RuntimeToggleConfig runtimeToggleConfig;
    private final Config mpConfig;
    private final RedeployHistoryService redeploys;
    private final DynamicTaskScheduler tasks;
    private final ConfigMetadataIndex metadata;
    private final OwnerChatDirectory ownerChats;
    private final SessionResolver sessions;
    private final Instance<TaskProviderAvailability> availability;
    private final List<ScheduleTemplateCatalog.Entry> templates;

    public ScheduleConsoleResource(@Location("console/schedule.html") Template scheduleTemplate,
                                    Scheduler scheduler,
                                    RuntimeToggleConfig runtimeToggleConfig,
                                    RedeployHistoryService redeploys,
                                    DynamicTaskScheduler tasks,
                                    ConfigMetadataIndex metadata,
                                    OwnerChatDirectory ownerChats,
                                    SessionResolver sessions,
                                    Instance<TaskProviderAvailability> availability,
                                    ConsoleConfig consoleConfig) {
        this.scheduleTemplate = scheduleTemplate;
        this.scheduler = scheduler;
        this.runtimeToggleConfig = runtimeToggleConfig;
        this.redeploys = redeploys;
        this.tasks = tasks;
        this.metadata = metadata;
        this.ownerChats = ownerChats;
        this.sessions = sessions;
        this.availability = availability;
        this.mpConfig = ConfigProvider.getConfig();
        this.templates = ScheduleTemplateCatalog.load(
                consoleConfig.schedule().templatesFile().map(java.nio.file.Path::of));
    }

    @GET
    public TemplateInstance page() {
        List<ScheduledJobView> jobs = JOBS.stream().map(this::toView).toList();
        RedeployRunView redeploy = redeploys.lastRun()
                .map(run -> RedeployRunView.of(run, redeploys.history().lastSuccessAt(), tasks.zone()))
                .orElse(null);
        var taskRows = tasks.list().stream().map(view -> {
            return ScheduledTaskView.of(view, TimeLabel.of(view.nextFire(), tasks.zone()));
        }).toList();
        return scheduleTemplate.data("active", "schedule").data("jobs", jobs).data("redeploy", redeploy)
                .data("agentTasks", taskRows).data("taskZone", tasks.zone().getId())
                .data("templateDestinations", ownerChats.knownChats().stream()
                        .filter(this::canDeliver)
                        .map(chat -> Map.of("id", destinationId(chat), "provider", chat.providerId(), "chat", chat.chatId()))
                        .toList())
                .data("taskTemplates", templates.stream().map(this::templateView).toList())
                .data("heartbeatAvailable", metadata.roots().stream().anyMatch(root -> root.prefix().equals("qlawkus.heartbeat")));
    }

    @POST
    @Path("/from-template")
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.APPLICATION_JSON)
    public Response createFromTemplate(@RestForm String time, @RestForm List<String> days,
            @RestForm String destination, @RestForm String prompt, @RestForm("template") String templateId) {
        var template = templates.stream().filter(entry -> entry.id().equals(templateId)).findFirst().orElse(null);
        if (template == null || !unavailableReason(template).isEmpty()) {
            return invalid("Choose an available template.");
        }
        if (prompt == null || prompt.isBlank()) {
            return invalid("Enter a prompt.");
        }
        var chat = ownerChats.knownChats().stream().filter(candidate -> destinationId(candidate).equals(destination))
                .filter(this::canDeliver).findFirst().orElse(null);
        if (chat == null) {
            return invalid("Choose an available owner chat.");
        }
        try {
            String cron = TemplateSchedule.parse(time, days).cron();
            String memoryId = sessions.resolve(SessionRequest.of(SessionOrigin.SCHEDULE)).id();
            tasks.create(memoryId, new TaskDestination(chat.providerId(), chat.chatId()), prompt.strip(), cron);
            return Response.noContent().build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            return invalid(e.getMessage());
        }
    }

    private static Response invalid(String message) {
        return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", message)).build();
    }

    private static String destinationId(OwnerChat chat) {
        return chat.providerId() + ":" + chat.chatId();
    }

    private boolean canDeliver(OwnerChat chat) {
        return !availability.isResolvable() || availability.get().isAvailable(chat.providerId());
    }

    private Map<String, Object> templateView(ScheduleTemplateCatalog.Entry entry) {
        String reason = unavailableReason(entry);
        return Map.of("id", entry.id(), "title", entry.title(), "description", entry.description(),
                "prompt", entry.prompt(), "time", entry.time(), "days", String.join(",", entry.days()),
                "unavailable", !reason.isEmpty(), "reason", reason);
    }

    private String unavailableReason(ScheduleTemplateCatalog.Entry entry) {
        return entry.requires().stream()
                .filter(name -> metadata.roots().stream().noneMatch(root -> root.prefix().equals(name))
                        || !mpConfig.getOptionalValue(name + ".enabled", Boolean.class).orElse(false))
                .map(ScheduleTemplateCatalog::capabilityLabel)
                .collect(Collectors.joining(", "));
    }

    private ScheduledJobView toView(JobDescriptor job) {
        ConfigValue value = mpConfig.getConfigValue(job.cronProperty());
        Trigger trigger = scheduler.getScheduledJob(job.identity());
        return new ScheduledJobView(
                job.identity(),
                job.label(),
                job.cronProperty(),
                value.getValue(),
                value.getSourceName(),
                ConfigSourceLabel.of(value.getSourceName()),
                shadowWarning(value),
                job.triggerPath(),
                label(trigger == null ? null : trigger.getPreviousFireTime()),
                label(trigger == null ? null : trigger.getNextFireTime()));
    }

    private String shadowWarning(ConfigValue value) {
        if (value.getSourceName() == null || value.getSourceOrdinal() <= runtimeToggleConfig.overrideOrdinal()) {
            return null;
        }
        return "Currently set by %s (ordinal %d); a saved override here will not take effect until that is removed."
                .formatted(ConfigSourceLabel.of(value.getSourceName()), value.getSourceOrdinal());
    }

    private TimeLabel label(Instant instant) {
        return TimeLabel.of(instant, tasks.zone());
    }
}
