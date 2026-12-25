package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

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

    private static void assertPortuguese(String tool, String arguments, ApprovalEffect expected) throws Exception {
        assertEquals(expected, TaskSummaries.TABLE.describe(tool, JSON.readTree(arguments), "pt").orElseThrow());
    }

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return TaskSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
