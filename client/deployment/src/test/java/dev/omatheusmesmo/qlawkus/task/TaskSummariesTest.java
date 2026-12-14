package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import org.junit.jupiter.api.Test;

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

    private static ApprovalEffect describe(String tool, String arguments) throws Exception {
        return TaskSummaries.TABLE.describe(tool, JSON.readTree(arguments)).orElseThrow();
    }
}
