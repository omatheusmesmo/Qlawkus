package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.json.JsonIntegerSchema;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

/**
 * Pins the agent-facing contract of the scheduling tools: the wording the model reads, which destination a
 * task gets from the conversation it was made in, how blank optional arguments are read, and the plain-words
 * answers that say where a reply will go.
 */
@QuarkusTest
class TaskSchedulerToolTest {

    private static final String RECURRING = "0 0 9 * * ? 2099";
    private static final String CONVERSATION = "task-tool-test";
    private static final Pattern ID = Pattern.compile("qlawkus-task-[0-9a-f-]{36}");

    @Inject
    @QlawTool
    TaskSchedulerTool tool;

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    TaskDestinationResolver destinations;

    @Inject
    Scheduler scheduler;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    QlawToolProvider toolProvider;

    @Inject
    ScheduledTaskStore store;

    @Inject
    AgentConfig config;

    @Inject
    OutsideContent outside;

    @InjectMock
    OwnerChatDirectory owners;

    @InjectMock
    TaskProviderAvailability availability;

    @BeforeEach
    void noConversationAndNoOwnerChatUnlessATestSetsOne() {
        delivery.clear();
        when(owners.lastChat(anyString())).thenReturn(Optional.empty());
        when(owners.mostRecent()).thenReturn(Optional.empty());
        when(availability.isAvailable(anyString())).thenReturn(true);
    }

    @AfterEach
    void cancelEverythingItCreated() {
        delivery.clear();
        tasks.list().forEach(view -> tasks.cancel(view.task().id()));
    }

    @Test
    void theSchedulingToolsAreDiscoveredAtBuildTime() {
        Set<String> names = toolSpecifications().stream().map(ToolSpecification::name)
                .collect(Collectors.toSet());

        assertTrue(names.containsAll(List.of("scheduleTask", "listScheduledTasks", "cancelScheduledTask",
                "listScheduleDestinations")), names.toString());
    }

    @Test
    void theScheduleDescriptionCarriesTheWorkedCronExamplesAndTheTimezone() {
        String description = specification("scheduleTask").description();

        assertTrue(description.contains("0 0/5 * * * ? *"), description);
        assertTrue(description.contains("0 0 9 ? * MON-FRI *"), description);
        assertTrue(description.contains("inMinutes"), description);
        assertTrue(description.contains("qlawkus.agent.timezone"), description);
        assertTrue(description.contains("must not ask the owner"), description);
    }

    @Test
    void theScheduleToolTakesNoChatIdAndTaskOrCrewTemplateAreOptionalInSchema() {
        ToolSpecification spec = specification("scheduleTask");

        assertEquals(Set.of("task", "cron", "inMinutes", "providerId", "crewTemplate", "values", "repeat"),
                spec.parameters().properties().keySet());
        assertEquals(List.of(), spec.parameters().required());
    }

    @Test
    void everyOptionalParameterTellsTheModelToOmitItRatherThanSendEmpty() {
        Map<String, JsonSchemaElement> properties = specification("scheduleTask").parameters().properties();

        for (String optional : List.of("task", "cron", "inMinutes", "providerId", "crewTemplate")) {
            assertTrue(descriptionOf(properties.get(optional)).contains("do not send an empty string"),
                    optional + ": " + descriptionOf(properties.get(optional)));
        }
    }

    @Test
    void noToolDescriptionAsksTheModelForAChatId() {
        for (ToolSpecification spec : toolSpecifications()) {
            assertFalse(spec.description().toLowerCase().contains("chat id")
                    || spec.description().contains("chatId"), spec.name() + ": " + spec.description());
            assertFalse(spec.parameters() != null && spec.parameters().properties().containsKey("chatId"), spec.name());
        }
    }

    @Test
    void theListAndCancelDescriptionsSayToConfirmRecurringTasksAndCancelOnlyListedIds() {
        assertTrue(specification("listScheduledTasks").description().contains("confirm a recurring task"),
                specification("listScheduledTasks").description());
        assertTrue(specification("cancelScheduledTask").description().contains("never make one up"),
                specification("cancelScheduledTask").description());
    }

    @Test
    void aBlankOptionalArgumentSentAsAnEmptyStringIsAbsentNotAConversionError() {
        delivery.set("telegram:42", "telegram", "42");
        outside.shown(CONVERSATION, List.of(UserMessage.from("Remind me to stretch every morning.")));

        String reply = execute("scheduleTask",
                "{\"task\":\"stretch\",\"cron\":\"0 0 9 * * ? 2099\",\"inMinutes\":\"\",\"providerId\":\"\"}");

        assertTrue(reply.startsWith("Scheduled task qlawkus-task-"), reply);
        assertEquals(1, tasks.list().size());
    }

    @Test
    void aCrewWorkerCannotScheduleATaskBecauseItWouldOutliveTheCrew() {
        delivery.set(ConversationId.crew("0123456789abcdef", "research"), "telegram", "42");

        String reply = tool.scheduleTask("stretch", RECURRING, null, null);

        assertTrue(reply.startsWith("Not run"), reply);
        assertTrue(tasks.list().isEmpty());
    }

    @Test
    void aZeroInMinutesWithACronIsTheSameAsOmittingIt() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", RECURRING, "0", null);

        assertTrue(reply.startsWith("Scheduled task qlawkus-task-"), reply);
        assertFalse(tasks.list().get(0).task().oneShot());
    }

    @Test
    void aZeroInMinutesWithoutACronIsStillNoTiming() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", "", "0", null);

        assertTrue(reply.startsWith("Error:"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aMessagingConversationDeliversBackToItsChatWhenNoProviderIsGiven() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("drink water", RECURRING, null, null);

        assertTrue(reply.startsWith("Scheduled task qlawkus-task-"), reply);
        assertTrue(reply.contains("delivers to your Telegram chat"), reply);
        assertEquals(1, tasks.list().size());
        assertEquals(new TaskDestination("telegram", "42"), tasks.list().get(0).task().destination());
        assertEquals("telegram:42", tasks.list().get(0).task().memoryId());
    }

    @Test
    void aTaskScheduledFromAThreadDeliversBackToThatThread() {
        delivery.set("discord:42", "discord", "42", "777", false);

        tool.scheduleTask("drink water", RECURRING, null, null);

        assertEquals(new TaskDestination("discord", "42", "777"), tasks.list().get(0).task().destination());
    }

    @Test
    void aTaskForAnotherProviderNeverCarriesTheThreadOfTheOrigin() {
        delivery.set("discord:42", "discord", "42", "777", false);
        when(owners.lastChat("telegram")).thenReturn(Optional.of(new OwnerChat("telegram", "99", Instant.now())));

        tool.scheduleTask("call mum", RECURRING, null, "telegram");

        assertEquals(new TaskDestination("telegram", "99"), tasks.list().get(0).task().destination());
    }

    @Test
    void theSameProviderNamedInAMessagingConversationStillMeansThatChat() {
        delivery.set("telegram:42", "telegram", "42");

        tool.scheduleTask("drink water", RECURRING, null, "Telegram");

        assertEquals(new TaskDestination("telegram", "42"), tasks.list().get(0).task().destination());
    }

    @Test
    void aProviderOtherThanTheOriginResolvesToTheOwnersLastChatOnIt() {
        delivery.set("telegram:42", "telegram", "42");
        when(owners.lastChat("discord")).thenReturn(Optional.of(new OwnerChat("discord", "99", Instant.now())));

        String reply = tool.scheduleTask("call mum", RECURRING, null, "discord");

        assertTrue(reply.contains("delivers to your Discord chat"), reply);
        assertEquals(new TaskDestination("discord", "99"), tasks.list().get(0).task().destination());
    }

    @Test
    void aRestCallWithNoProviderDeliversToTheOwnersMostRecentChat() {
        delivery.set(ConversationId.REST, "rest", null);
        when(owners.mostRecent()).thenReturn(Optional.of(new OwnerChat("discord", "99", Instant.now())));

        String reply = tool.scheduleTask("ping me", RECURRING, null, null);

        assertTrue(reply.startsWith("Scheduled task qlawkus-task-"), reply);
        assertTrue(reply.contains("delivers to your Discord chat"), reply);
        assertEquals(new TaskDestination("discord", "99"), tasks.list().get(0).task().destination());
        assertEquals(ConversationId.REST, tasks.list().get(0).task().memoryId(),
                "the task still belongs to the REST conversation that created it");
    }

    @Test
    void aConsoleTurnFindsARestoredDiscordChatAndSchedulesItsFiveMinuteReminderOnlyOnce() {
        restoreDiscordTask("discord:legacy-chat", "legacy-chat");
        delivery.set(ConversationId.REST, "rest", null);
        assertTrue(tool.listScheduleDestinations().contains("discord: available"));
        assertFalse(tool.listScheduleDestinations().contains("legacy-chat"));

        var turn = AgentTurn.open(ConversationId.REST, "rest", true);
        Instant before = Instant.now();
        String result;
        try {
            result = tool.scheduleTask("test reminder", null, "5", "Discord");
            assertEquals(result, tool.scheduleTask("test reminder", "", "5", "discord"));
        } finally {
            turn.close("ok");
        }
        String id = idOf(result);
        assertTrue(result.contains("delivers to your Discord chat"), result);
        assertEquals(2, tasks.list().size(), "the restored job and one new reminder");
        TaskView reminder = tasks.list().stream().filter(view -> view.task().id().equals(id)).findFirst().orElseThrow();
        assertEquals(new TaskDestination("discord", "legacy-chat"), reminder.task().destination());
        assertTrue(reminder.task().oneShot());
        assertTrue(reminder.nextFire().isAfter(before.plusSeconds(297)));
        assertTrue(reminder.nextFire().isBefore(Instant.now().plusSeconds(301)));
        assertTrue(store.loadAll().stream().anyMatch(task -> task.id().equals(id)));
    }

    @Test
    void sharedLegacyMemoryCannotAuthorizeAnArbitraryChat() {
        restoreDiscordTask(ConversationId.SHARED, "legacy-chat");
        delivery.set(ConversationId.REST, "rest", null);
        when(owners.mostRecent()).thenReturn(Optional.of(new OwnerChat("telegram", "safe-chat", Instant.now())));

        String result = tool.scheduleTask("test reminder", null, "5", "discord");

        assertTrue(result.contains("UNCONFIRMED_DESTINATION"), result);
        assertTrue(result.contains("send one message"), result);
        assertFalse(result.contains("legacy-chat") || result.contains("safe-chat"), result);
        assertEquals(1, tasks.list().size());
    }

    @Test
    void ambiguousLegacyChatsAskForOneConfirmationAndTheLatestAcceptedChatWins() {
        restoreDiscordTask("discord:first-chat", "first-chat");
        restoreDiscordTask("discord:second-chat", "second-chat");
        delivery.set(ConversationId.REST, "rest", null);

        String result = tool.scheduleTask("test reminder", null, "5", "discord");

        assertTrue(result.contains("AMBIGUOUS_DESTINATION"), result);
        assertTrue(result.contains("write from the chat"), result);
        assertTrue(tool.listScheduleDestinations().contains("discord: AMBIGUOUS_DESTINATION"));
        assertEquals(2, tasks.list().size());

        when(owners.lastChat("discord")).thenReturn(Optional.of(new OwnerChat("discord", "first-chat", Instant.now())));
        String id = idOf(tool.scheduleTask("test reminder", null, "5", "discord"));
        assertEquals(new TaskDestination("discord", "first-chat"), tasks.list().stream()
                .filter(view -> view.task().id().equals(id)).findFirst().orElseThrow().task().destination());
    }

    @Test
    void aDisabledProviderIsReportedAndTheTaskIsNotScheduled() {
        restoreDiscordTask("discord:legacy-chat", "legacy-chat");
        delivery.set(ConversationId.REST, "rest", null);
        when(availability.isAvailable("discord")).thenReturn(false);

        assertTrue(tool.scheduleTask("test reminder", null, "5", "discord").contains("PROVIDER_UNAVAILABLE"));
        assertTrue(tool.listScheduleDestinations().contains("discord: PROVIDER_UNAVAILABLE"));
        assertEquals(1, tasks.list().size());
    }

    private void restoreDiscordTask(String memoryId, String chat) {
        store.save(new ScheduledTask("qlawkus-task-" + UUID.randomUUID(), memoryId,
                new TaskDestination("discord", chat), "legacy recurring reminder", RECURRING, false,
                Instant.parse("2026-11-01T10:00:00Z"), TaskStatus.ACTIVE));
        tasks.restore();
    }

    @Test
    void aRestCallWithNoChatYetSchedulesIntoItsOwnConversation() {
        delivery.set(ConversationId.REST, "rest", null);

        assertTrue(tool.listScheduleDestinations().contains("this conversation"), tool.listScheduleDestinations());
        String first = tool.scheduleTask("ping me", RECURRING, null, null);
        String second = tool.scheduleTask("ping me again", RECURRING, null, null);

        assertTrue(first.startsWith("Scheduled task qlawkus-task-"), first);
        assertTrue(first.contains("the reply stays in the conversation that scheduled it"), first);
        assertTrue(second.startsWith("Scheduled task qlawkus-task-"), "a task of its own is no unconfirmed chat: " + second);
        assertEquals(List.of(TaskDestination.CONVERSATION, TaskDestination.CONVERSATION),
                tasks.list().stream().map(view -> view.task().destination()).toList());
        assertTrue(tool.listScheduleDestinations().contains("this conversation"), tool.listScheduleDestinations());
    }

    @Test
    void anUnattendedConversationWithNoChatHasNowhereToAnswer() {
        delivery.set(ConversationId.HEARTBEAT, null, null);

        String reply = tool.scheduleTask("ping me", RECURRING, null, null);

        assertTrue(reply.contains("NO_DESTINATION"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aRestCallNamingAProviderWithNoChatYetSaysSoInPlainWords() {
        delivery.set(ConversationId.REST, "rest", null);
        when(owners.lastChat("telegram")).thenReturn(Optional.empty());

        String reply = tool.scheduleTask("ping me", RECURRING, null, "telegram");

        assertTrue(reply.startsWith("Error:"), reply);
        assertTrue(reply.contains("no chat to deliver to on Telegram yet"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void restIsNotAMessagingChannelAndCannotBeADestination() {
        delivery.set(ConversationId.REST, "rest", null);

        String reply = tool.scheduleTask("ping", RECURRING, null, "rest");

        assertTrue(reply.startsWith("Error:"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aCallWithNoConversationIsRefused() {
        String reply = tool.scheduleTask("ping", RECURRING, null, "telegram");

        assertTrue(reply.startsWith("Error:"), reply);
        assertTrue(reply.contains("conversation"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void exactlyOneOfCronOrInMinutesIsAccepted() {
        delivery.set("telegram:42", "telegram", "42");

        try (ToolCallOutcome call = ToolCallOutcome.open()) {
            assertTrue(tool.scheduleTask("ping", RECURRING, "30", null).startsWith("Error:"));
            assertEquals(Optional.of(ToolOutcome.ERROR), call.reported());
        }
        assertTrue(tool.scheduleTask("ping", null, null, null).startsWith("Error:"));
        assertTrue(tool.scheduleTask("ping", "", "", null).startsWith("Error:"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void inMinutesSchedulesAOneTimeTaskAtThatDelay() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", "", "120", null);

        assertTrue(reply.startsWith("Scheduled task qlawkus-task-"), reply);
        TaskView view = tasks.list().get(0);
        assertTrue(view.task().oneShot());
        long minutesAway = Duration.between(Instant.now(), view.nextFire()).toMinutes();
        assertTrue(minutesAway >= 118 && minutesAway <= 120, "about two hours away: " + minutesAway);
    }

    @Test
    void inMinutesThatIsNotAWholeNumberIsRefusedInWords() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", "", "soon", null);

        assertTrue(reply.startsWith("Error:"), reply);
        assertTrue(reply.contains("whole number of minutes"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void inMinutesOutsideTheAllowedRangeIsRefused() {
        delivery.set("telegram:42", "telegram", "42");

        assertTrue(tool.scheduleTask("stretch", "", "-5", null).startsWith("Error:"));
        assertTrue(tool.scheduleTask("stretch", "", "525601", null).startsWith("Error:"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aBlankOrOverlongTaskIsRefusedWithoutScheduling() {
        delivery.set("telegram:42", "telegram", "42");

        assertTrue(tool.scheduleTask("   ", RECURRING, null, null).startsWith("Error:"));
        String overlong = "x".repeat(DynamicTaskScheduler.MAX_TASK_LENGTH + 1);
        assertTrue(tool.scheduleTask(overlong, RECURRING, null, null).startsWith("Error:"));
        assertEquals(0, tasks.list().size());
    }

    @Test
    void anInvalidCronIsRefusedWithoutScheduling() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", "every tuesday", null, null);

        assertTrue(reply.startsWith("Error:"), reply);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void aFullTaskListIsRefusedWithTheCap() {
        delivery.set("telegram:42", "telegram", "42");
        for (int i = 0; i < DynamicTaskScheduler.MAX_TASKS; i++) {
            tasks.create("telegram:42", new TaskDestination("telegram", "42"), "task " + i, RECURRING);
        }

        String reply = tool.scheduleTask("one too many", RECURRING, null, null);

        assertTrue(reply.startsWith("Error:"), reply);
        assertTrue(reply.contains(String.valueOf(DynamicTaskScheduler.MAX_TASKS)), reply);
    }

    @Test
    void aConfirmationNamesTheTimezoneTheCronRunsIn() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", RECURRING, null, null);

        assertTrue(reply.contains(config.timezone()), reply);
    }

    @Test
    void everyConfirmationStatesThatSchedulesSurviveARestartAndHowAMissedOneIsHandled() {
        delivery.set("telegram:42", "telegram", "42");

        String reply = tool.scheduleTask("stretch", RECURRING, null, null);

        assertTrue(reply.contains("survive a restart"), reply);
        assertTrue(reply.contains("redeploy"), reply);
        assertTrue(reply.contains("reported as missed"), reply);
        assertTrue(reply.contains("not run"), reply);
        assertTrue(reply.contains("best effort"), reply);
        assertFalse(reply.contains("lost"), reply);
    }

    @Test
    void listShowsWhereEachReplyGoesInTheSameWordsAsTheConfirmation() {
        delivery.set("telegram:42", "telegram", "42");
        String reply = tool.scheduleTask("stretch", RECURRING, null, null);

        String listing = tool.listScheduledTasks();

        assertTrue(reply.contains("delivers to your Telegram chat"), reply);
        assertTrue(listing.contains("delivers to your Telegram chat"), listing);
        assertFalse(listing.contains("telegram:"), listing);
        assertTrue(listing.contains("stretch"), listing);
        assertTrue(listing.contains("recurring"), listing);
        assertTrue(listing.contains("survive a restart"), listing);
        assertFalse(listing.contains("lost"), listing);
    }

    @Test
    void aOneTimeTaskThatARestartCutIsListedAsInterruptedAndNotAsNeverRun() {
        ScheduledTask cut = new ScheduledTask("qlawkus-task-" + UUID.randomUUID(), "telegram:42",
                TaskDestination.CONVERSATION, "pay the bill", "0 0 12 15 6 ? 2020", true,
                Instant.parse("2026-11-01T10:00:00Z"), TaskStatus.ACTIVE)
                .withRuns(new TaskRuns(LocalDate.parse("2026-11-01"), 1, 0));
        store.save(cut);
        tasks.restore();

        String listing = tool.listScheduledTasks();

        assertTrue(listing.contains("interrupted by a restart while it ran, so it may have partly run"), listing);
        assertFalse(listing.contains("missed while the agent was down"), listing);
        assertTrue(tool.cancelScheduledTask(cut.id()).startsWith("Cancelled task " + cut.id()));
    }

    @Test
    void aTaskThatWasDueWhileTheAgentWasDownIsListedAsMissedAndCanBeCancelled() {
        ScheduledTask due = new ScheduledTask("qlawkus-task-" + UUID.randomUUID(), "telegram:42",
                new TaskDestination("telegram", "42"), "pay the bill", "0 0 12 15 6 ? 2020", true,
                Instant.parse("2026-11-01T10:00:00Z"), TaskStatus.ACTIVE);
        store.save(due);
        tasks.restore();

        String listing = tool.listScheduledTasks();

        assertTrue(listing.contains(due.id()), listing);
        assertTrue(listing.contains("missed while the agent was down"), listing);
        assertTrue(listing.contains("cancel"), listing);
        assertTrue(tool.cancelScheduledTask(due.id()).startsWith("Cancelled task " + due.id()));
        assertFalse(tool.listScheduledTasks().contains(due.id()));
    }

    @Test
    void listSaysSoWhenThereIsNothingScheduled() {
        assertEquals("No scheduled tasks.", tool.listScheduledTasks().lines().findFirst().orElseThrow());
    }

    @Test
    void cancelRemovesATaskAndRefusesOneAlreadyGone() {
        delivery.set("telegram:42", "telegram", "42");
        String id = idOf(tool.scheduleTask("stretch", RECURRING, null, null));

        String cancelled = tool.cancelScheduledTask(id);
        String again = tool.cancelScheduledTask(id);

        assertTrue(cancelled.startsWith("Cancelled task " + id), cancelled);
        assertTrue(again.startsWith("Error:"), again);
        assertEquals(0, tasks.list().size());
    }

    @Test
    void cancelRefusesAnIdThatIsNotAnAgentTask() {
        String reply = tool.cancelScheduledTask("not-a-task");

        assertTrue(reply.startsWith("Error:"), reply);
    }

    @Test
    void scheduleTaskValidatesMutuallyExclusiveTaskAndCrewTemplateAndDisplaysCrewLabel() {
        delivery.set("telegram:42", "telegram", "42");
        assertTrue(tool.scheduleTask("do work", RECURRING, null, null, "daily-audit", Map.of()).startsWith("Error:"));
        assertTrue(tool.scheduleTask(null, RECURRING, null, null, null, Map.of()).startsWith("Error:"));
        assertTrue(tool.scheduleTask("do work", RECURRING, null, null, null, Map.of("repo", "acme/app"))
                .startsWith("Error:"));
        assertTrue(tool.scheduleTask(null, RECURRING, null, null, "daily-audit", Map.of("repo", "acme/app"))
                .contains("specialists"));
        assertEquals(0, tasks.list().size());

        ScheduledCrewStarter starter = new ScheduledCrewStarter() {
            @Override
            public void validate(String templateId, Map<String, String> values) {
                if ("missing".equals(templateId)) {
                    throw new IllegalArgumentException("That crew template does not exist.");
                }
            }

            @Override
            public String start(String templateId, Map<String, String> values, String memoryId,
                    TaskDestination destination) {
                return "crew-1";
            }

            @Override
            public boolean isActive(String crewId) {
                return false;
            }
        };
        DynamicTaskScheduler withStarter = new DynamicTaskScheduler(
                scheduler, null, mock(ConversationLifecycle.class), delivery, null, null, config, store,
                new TaskAudit(null), null, starter);
        TaskSchedulerTool toolWithStarter = new TaskSchedulerTool(withStarter, delivery, destinations, starter);

        assertTrue(toolWithStarter.scheduleTask(null, RECURRING, null, null, "missing", Map.of()).startsWith("Error:"));
        Map<String, String> withNullValue = new HashMap<>();
        withNullValue.put("repo", null);
        String nullValue = toolWithStarter.scheduleTask(null, RECURRING, null, null, "daily-audit", withNullValue);
        assertTrue(nullValue.startsWith("Error:") && nullValue.contains("must not be null"), nullValue);
        assertEquals(0, tasks.list().size());
        String scheduled = toolWithStarter.scheduleTask(null, RECURRING, null, null, "daily-audit",
                Map.of("repo", "acme/app"));
        assertTrue(scheduled.startsWith("Scheduled task qlawkus-task-"), scheduled);
        try {
            String listing = toolWithStarter.listScheduledTasks();
            assertTrue(listing.contains("| crew: daily-audit with {repo=acme/app} (viewCrewTemplate"), listing);
        } finally {
            withStarter.list().forEach(view -> withStarter.cancel(view.task().id()));
        }
    }

    private List<ToolSpecification> toolSpecifications() {
        return toolProvider.provideTools(null).tools().keySet().stream().toList();
    }

    private ToolSpecification specification(String name) {
        return toolSpecifications().stream().filter(spec -> spec.name().equals(name)).findFirst().orElseThrow();
    }

    private String execute(String name, String arguments) {
        ToolExecutor executor = toolProvider.provideTools(null).tools().entrySet().stream()
                .filter(entry -> entry.getKey().name().equals(name))
                .map(Map.Entry::getValue)
                .findFirst().orElseThrow();
        return executor.execute(ToolExecutionRequest.builder().name(name).arguments(arguments).build(),
                CONVERSATION);
    }

    private static String descriptionOf(JsonSchemaElement element) {
        if (element instanceof JsonStringSchema text) {
            return text.description();
        }
        if (element instanceof JsonIntegerSchema number) {
            return number.description();
        }
        throw new AssertionError("no description on " + element);
    }

    private static String idOf(String reply) {
        Matcher matcher = ID.matcher(reply);
        assertTrue(matcher.find(), "the reply names the task: " + reply);
        return matcher.group();
    }

    @ApplicationScoped
    static class AvailableProviders implements TaskProviderAvailability {
        @Override
        public boolean isAvailable(String providerId) {
            return true;
        }
    }
}
