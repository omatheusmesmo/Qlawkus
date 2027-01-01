package dev.omatheusmesmo.qlawkus.task;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.approval.SettlesArguments;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.OutlivesTheTurn;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@QlawTool
@ApplicationScoped
public class TaskSchedulerTool implements ApprovalSummary, SettlesArguments, FollowUpTools {

    private static final Set<String> FOLLOW_UPS = Set.of("cancelScheduledTask");
    private static final String LAST = "last";
    private static final String ONE_OF = "give exactly one of task, crewTemplate or repeat";

    private static final String DURABILITY = "Schedules survive a restart, redeploy or crash. A one-time task "
            + "that was due while the agent was down is reported as missed and is not run; it stays listed until "
            + "it is cancelled. Delivery is best effort.";

    private static final String CREW_REFUSAL = "Not run: a crew worker cannot schedule tasks, because a task "
            + "would outlive the crew. Say in your result what should be scheduled.";
    private static final String MISSED_NOTE = "missed while the agent was down or paused, not run: cancel it to remove it";
    private static final String INTERRUPTED_NOTE = "interrupted by a restart while it ran, so it may have partly run, "
            + "and it is not run again: cancel it to remove it";
    private static final String INVALID_NOTE = "invalid schedule, it never runs: cancel it to remove it";
    private static final String PAUSED_NOTE = "paused after %d failed runs in a row: "
            + "only the owner can resume it, on the Schedule page of the console";
    private final DynamicTaskScheduler scheduler;
    private final AgentDeliveryContext delivery;
    private final TaskDestinationResolver destinations;
    private final Supplier<ScheduledCrewStarter> crewStarter;
    private final WorkingMemoryStore memory;

    public TaskSchedulerTool(DynamicTaskScheduler scheduler, AgentDeliveryContext delivery,
            TaskDestinationResolver destinations) {
        this(scheduler, delivery, destinations, (ScheduledCrewStarter) null);
    }

    public TaskSchedulerTool(DynamicTaskScheduler scheduler, AgentDeliveryContext delivery,
            TaskDestinationResolver destinations, ScheduledCrewStarter crewStarter) {
        this(scheduler, delivery, destinations, crewStarter, null);
    }

    public TaskSchedulerTool(DynamicTaskScheduler scheduler, AgentDeliveryContext delivery,
            TaskDestinationResolver destinations, ScheduledCrewStarter crewStarter, WorkingMemoryStore memory) {
        this(scheduler, delivery, destinations, () -> crewStarter, memory);
    }

    @Inject
    public TaskSchedulerTool(DynamicTaskScheduler scheduler, AgentDeliveryContext delivery,
            TaskDestinationResolver destinations, Instance<ScheduledCrewStarter> crewStarters,
            WorkingMemoryStore memory) {
        this(scheduler, delivery, destinations,
                () -> crewStarters != null && crewStarters.isResolvable() ? crewStarters.get() : null, memory);
    }

    private TaskSchedulerTool(DynamicTaskScheduler scheduler, AgentDeliveryContext delivery,
            TaskDestinationResolver destinations, Supplier<ScheduledCrewStarter> crewStarter,
            WorkingMemoryStore memory) {
        this.scheduler = scheduler;
        this.delivery = delivery;
        this.destinations = destinations;
        this.crewStarter = crewStarter;
        this.memory = memory;
    }

    @Override
    public Set<String> followUps() {
        return FOLLOW_UPS;
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return scheduler.hasTasks();
    }

    public String scheduleTask(String task, String cron, String inMinutes, String providerId) {
        return scheduleTask(task, cron, inMinutes, providerId, null, null);
    }

    public String scheduleTask(String task, String cron, String inMinutes, String providerId, String crewTemplate,
            Map<String, String> values) {
        return scheduleTask(task, cron, inMinutes, providerId, crewTemplate, values, null);
    }

    @OutlivesTheTurn
    @Tool("Schedule a reminder, a recurring job, a confirmed crew template or a finished request again, at the owner's "
            + "request, and deliver its reply to a chat. Give one of task, crewTemplate or repeat, and one timing: "
            + "inMinutes (\"in 20 minutes\" is inMinutes 20) or cron. Cron is Quartz: seconds minutes hours "
            + "day-of-month month day-of-week year, with ? in the day you do not use. Every 5 minutes is "
            + "\"0 0/5 * * * ? *\"; weekdays at nine is \"0 0 9 ? * MON-FRI *\"; once at noon on 15 June 2027 is "
            + "\"0 0 12 15 6 ? 2027\". It runs in the agent's timezone (qlawkus.agent.timezone). "
            + "The task runs without this conversation in view and must not ask the owner questions, because nobody "
            + "answers them there. The reply goes to this chat, else the owner's known chat, else this conversation. "
            + "On a destination error, ask the owner the one question it implies and wait. Never switch to a different "
            + "provider. Tell the owner the task id, next run, timezone and destination from the result. Confirm a "
            + "recurring task with listScheduledTasks.")
    public String scheduleTask(
            @P(value = "What to do, as a complete instruction with every detail it needs. Omit it (do not send an "
                    + "empty string) when crewTemplate is used.", required = false) String task,
            @P(value = "Quartz cron for a recurring task or one fixed date. Omit it (do not send an empty string or 0) "
                    + "when inMinutes is used.", required = false) String cron,
            @P(value = "Whole minutes from now for a one-time task. Omit it (do not send an empty string or 0) when "
                    + "cron is used.", required = false) String inMinutes,
            @P(value = "Messaging provider, telegram or discord, only when the owner names one; never guess it. "
                    + "Otherwise omit it (do not send an empty string).", required = false) String providerId,
            @P(value = "Confirmed crew template id from listCrewTemplates. Omit it (do not send an empty string) when "
                    + "task is used.", required = false) String crewTemplate,
            @P(value = "Placeholder values of the crewTemplate, by name.", required = false) Map<String, String> values,
            @P(value = "Instead of task: last, for the owner's last finished request here, or a finished crew id. "
                    + "Its words and destination are copied.", required = false) String repeat) {
        if (ConversationId.isCrew(delivery.memoryId())) {
            return CREW_REFUSAL;
        }
        var origin = delivery.snapshot();
        if (isBlank(origin.memoryId())) {
            return error("there is no conversation to schedule this for");
        }
        var request = new ScheduleRequest(origin.providerId(), origin.chatId(), strip(task), strip(cron),
                strip(inMinutes), TaskDestinationResolver.providerName(providerId), strip(crewTemplate),
                valuesOrEmpty(values), strip(repeat));
        AgentTurn turn = AgentTurn.current();
        if (turn == null) {
            turn = AgentTurn.forConversation(origin.memoryId()).filter(AgentTurn::streamed).orElse(null);
        }
        return turn == null ? schedule(origin, request) : turn.toolResultOnce(request, () -> schedule(origin, request));
    }

    private String schedule(AgentDeliveryContext.Snapshot origin, ScheduleRequest request) {
        try {
            boolean hasTask = !isBlank(request.task());
            boolean hasTemplate = !isBlank(request.crewTemplate());
            if (!isBlank(request.repeat())) {
                return repeat(origin, request);
            }
            if (hasTask == hasTemplate) {
                throw new IllegalArgumentException(ONE_OF);
            }
            if (!hasTemplate && !request.values().isEmpty()) {
                throw new IllegalArgumentException("values applies only with crewTemplate");
            }
            if (hasTemplate && (crewStarter == null || crewStarter.get() == null)) {
                throw new IllegalStateException("scheduled crew templates require the specialists capability");
            }
            TaskDestination destination = destinations.resolve(origin, request.provider());
            String resolvedCron = cronFor(request.cron(), request.inMinutes());
            if (hasTemplate) {
                return scheduled(scheduler.createCrewTemplate(origin.memoryId(), destination, request.crewTemplate(),
                        request.values(), resolvedCron));
            }
            return scheduled(scheduler.create(origin.memoryId(), destination, request.task(), resolvedCron));
        } catch (TaskDestinationResolver.Problem problem) {
            Log.infof("Schedule destination resolution failed code=%s", problem.code());
            return error("[" + problem.code() + "] " + problem.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return error(e.getMessage());
        }
    }

    private String repeat(AgentDeliveryContext.Snapshot origin, ScheduleRequest request) {
        PastRun run = pastRun(origin, request.repeat(), request.task(), request.crewTemplate() != null
                || request.provider() != null || !request.values().isEmpty());
        return scheduled(scheduler.create(run.memoryId(), run.destination(), run.request(),
                cronFor(request.cron(), request.inMinutes()))) + " Copied request: " + run.request();
    }

    /**
     * A repeat that waits for the owner is queued with the words it copies. {@code last} goes away with them, because it
     * would be another request by then. A crew stays, because it also says where the reply goes, and it does not change.
     */
    @Override
    public JsonNode settle(String toolName, JsonNode arguments, String memoryId) {
        String repeat = text(arguments, "repeat");
        if (!toolName.equals("scheduleTask") || repeat == null || isBlank(memoryId) || ConversationId.isCrew(memoryId)) {
            return arguments;
        }
        var caller = delivery.snapshot();
        var origin = new AgentDeliveryContext.Snapshot(memoryId, caller.providerId(), caller.chatId(),
                caller.authenticatedOwner(), caller.unattended(), caller.threadId());
        PastRun run = pastRun(origin, repeat, text(arguments, "task"), text(arguments, "crewTemplate") != null
                || text(arguments, "providerId") != null || !arguments.path("values").isEmpty());
        cronFor(text(arguments, "cron"), text(arguments, "inMinutes"));
        ObjectNode settled = ((ObjectNode) arguments.deepCopy()).put("task", run.request());
        if (LAST.equalsIgnoreCase(repeat)) {
            settled.remove("repeat");
        }
        return settled;
    }

    private static String text(JsonNode arguments, String name) {
        return strip(arguments.path(name).asString(""));
    }

    /** The words may come with the repeat only when they are the ones it copies, as in a call that waited. */
    private PastRun pastRun(AgentDeliveryContext.Snapshot origin, String repeat, String task, boolean hasOthers) {
        if (hasOthers) {
            throw new IllegalArgumentException("repeat copies the destination and takes no crewTemplate, providerId or "
                    + "values");
        }
        PastRun run = LAST.equalsIgnoreCase(repeat) ? lastRequest(origin) : finishedCrew(origin, repeat);
        if (task != null && !task.equals(run.request().strip())) {
            throw new IllegalArgumentException(ONE_OF);
        }
        return run;
    }

    private PastRun lastRequest(AgentDeliveryContext.Snapshot origin) {
        if (memory == null) {
            throw new IllegalArgumentException("this conversation cannot be read");
        }
        String asked = FinishedRequests.latest(memory.getMessages(origin.memoryId()));
        return new PastRun(asked, origin.memoryId(), destinations.resolve(origin, null));
    }

    private PastRun finishedCrew(AgentDeliveryContext.Snapshot origin, String crewId) {
        ScheduledCrewStarter starter = crewStarter.get();
        if (starter == null) {
            throw new IllegalArgumentException("repeating a crew requires the specialists capability");
        }
        return starter.finished(crewId).filter(run -> origin.memoryId().equals(run.memoryId()))
                .orElseThrow(() -> new IllegalArgumentException("crew " + crewId + " has not finished with a "
                        + "result, or was not started from this conversation"));
    }

    @Tool("List the known messaging providers for scheduled reminders and whether each can receive one. "
            + "Use once when unsure of the destination. If the requested provider is missing or ambiguous, "
            + "ask the owner one question and wait. Use provider names only.")
    public String listScheduleDestinations() {
        var origin = delivery.snapshot();
        return isBlank(origin.memoryId()) ? error("there is no conversation") : destinations.describe(origin);
    }

    @ViewOf("scheduled task")
    @Tool("List the tasks the agent has scheduled: each task's id, its next run, its schedule in the agent's timezone, "
            + "where its reply goes, and its task text. A task that was due while the agent was down is listed as "
            + "missed and was not run. Use it to confirm a recurring task is set, and to find the id that "
            + "cancelScheduledTask needs.")
    public String listScheduledTasks() {
        List<TaskView> views = scheduler.list();
        if (views.isEmpty()) {
            return "No scheduled tasks.";
        }
        StringBuilder listing = new StringBuilder("Scheduled tasks (" + DURABILITY + "):");
        for (TaskView view : views) {
            ScheduledTask task = view.task();
            listing.append("\n- ").append(task.id())
                    .append(" | next run ").append(formatted(view.nextFire()))
                    .append(" | ").append(schedule(task))
                    .append(" | ").append(state(task))
                    .append(" | ").append(where(task.destination()));
            if (task.isCrewTemplate()) {
                listing.append(" | ").append(task.displayLabel());
                if (!task.crewValues().isEmpty()) {
                    listing.append(" with ").append(new TreeMap<>(task.crewValues()));
                }
                listing.append(" (viewCrewTemplate shows what it runs)");
            } else {
                listing.append(" | task: ").append(task.task());
            }
        }
        return listing.toString();
    }

    @Tool("Cancel a scheduled task so it never runs again. Pass the id exactly as scheduleTask or listScheduledTasks "
            + "printed it; never make one up. Cancelling also removes a task marked missed or invalid. Tell the owner "
            + "the task is cancelled.")
    public String cancelScheduledTask(
            @P("The task id, such as qlawkus-task-..., copied from listScheduledTasks or scheduleTask; never invent one.") String taskId) {
        try {
            if (scheduler.cancel(taskId)) {
                return "Cancelled task " + taskId + ".";
            }
        } catch (IllegalStateException e) {
            return error(e.getMessage());
        }
        return error("no task scheduled by the agent has id " + taskId);
    }

    private String cronFor(String cron, String inMinutes) {
        boolean hasCron = !isBlank(cron);
        Long minutes = minutesOf(inMinutes);
        if (hasCron == (minutes != null)) {
            throw new IllegalArgumentException("give exactly one of cron or inMinutes");
        }
        return hasCron ? cron.strip() : scheduler.cronInMinutes(minutes);
    }

    private static Long minutesOf(String inMinutes) {
        if (isBlank(inMinutes)) {
            return null;
        }
        long minutes;
        try {
            minutes = Long.parseLong(inMinutes.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("inMinutes must be a whole number of minutes, such as 20");
        }
        return minutes == 0 ? null : minutes;
    }

    private String scheduled(TaskView view) {
        ScheduledTask task = view.task();
        return "Scheduled task " + task.id() + ". Next run " + formatted(view.nextFire())
                + " (" + schedule(task) + "), " + where(task.destination()) + ". " + DURABILITY;
    }

    private String schedule(ScheduledTask task) {
        return task.oneShot() ? "one-time" : "recurring " + task.cron();
    }

    private static String state(ScheduledTask task) {
        return switch (task.status()) {
            case ACTIVE -> task.running() ? "running now" : "active";
            case MISSED -> task.interrupted() ? INTERRUPTED_NOTE : MISSED_NOTE;
            case INVALID -> INVALID_NOTE;
            case PAUSED -> PAUSED_NOTE.formatted(task.runs().failures());
        };
    }

    private String formatted(Instant instant) {
        if (instant == null) {
            return "none";
        }
        return instant.atZone(scheduler.zone()).toLocalDateTime().toString().replace('T', ' ')
                + " " + scheduler.zone().getId();
    }

    private static String where(TaskDestination destination) {
        if (TaskDestination.CONVERSATION.equals(destination)) {
            return "the reply stays in the conversation that scheduled it, because no messaging chat is known";
        }
        return "delivers to your " + displayName(destination.providerId()) + " chat";
    }

    private static String displayName(String provider) {
        return Character.toUpperCase(provider.charAt(0)) + provider.substring(1);
    }

    private static String error(String message) {
        ToolCallOutcome.report(ToolOutcome.ERROR);
        return "Error: " + message + ".";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String strip(String value) {
        return isBlank(value) ? null : value.strip();
    }

    /** Keeps null entries so {@link DynamicTaskScheduler} refuses them, rather than dropping a placeholder quietly. */
    private static Map<String, String> valuesOrEmpty(Map<String, String> raw) {
        return raw == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return TaskSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return TaskSummaries.TABLE.describe(toolName, arguments, language);
    }

    private record ScheduleRequest(String originProvider, String originChat, String task, String cron,
            String inMinutes, String provider, String crewTemplate, Map<String, String> values, String repeat) {
    }
}
