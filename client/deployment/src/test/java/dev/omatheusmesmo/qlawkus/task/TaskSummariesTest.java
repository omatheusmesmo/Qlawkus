package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;

class TaskSummariesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void cancellingATaskQuotesItsIdAndNamesTheAction() throws Exception {
        ApprovalEffect effect = describe("cancelScheduledTask", "{\"taskId\":\"qlawkus-task-42\"}");

        assertEquals("Approve cancelling a scheduled task?", effect.title());
        assertEquals("Cancel \"qlawkus-task-42\"", effect.summary());
        assertEquals("Cancel", effect.approveLabel());
        assertEquals("Keep", effect.denyLabel());
    }

    @Test
    void aMissingIdReadsAsAScheduledTask() throws Exception {
        assertEquals("Cancel a scheduled task", describe("cancelScheduledTask", "{}").summary());
    }

    @Test
    void aPortugueseConversationReadsTheCardInPortuguese() throws Exception {
        assertPortuguese("cancelScheduledTask", "{\"taskId\":\"task-42\"}",
                new ApprovalEffect("Aprovar o cancelamento de uma tarefa agendada?",
                        "Cancelar \"task-42\"", "Cancelar", "Manter"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            en | "inMinutes":"20"             | Schedule in 20 minutes: "%s"
            pt | "inMinutes":"20"             | Agendar em 20 minutos: "%s"
            en | "cron":"0 0 9 ? * MON-FRI *" | Schedule with cron 0 0 9 ? * MON-FRI *: "%s"
            """)
    void schedulingShowsWhenAndTheWholeTask(String language, String when, String expected) throws Exception {
        String task = "Read the notes and tell me what changed. ".repeat(5).strip();

        assertEquals(expected.formatted(task), TaskSummaries.TABLE.describe("scheduleTask",
                JSON.readTree("{\"task\":\"" + task + "\"," + when + "}"), language).orElseThrow().summary());
    }

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, TaskSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return TaskSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
