package dev.omatheusmesmo.qlawkus.messaging.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.observability.api.event.AiServiceResponseReceivedEvent;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

class ToolProgressRouterWorkTest {

    private static final Map<String, AccessClass> CLASSES = Map.of(
            "readNote", AccessClass.READ,
            "createNote", AccessClass.CREATE,
            "deleteNote", AccessClass.DELETE,
            "runScript", AccessClass.EXECUTE);

    private ToolProgressRouter router;

    @BeforeEach
    void setUp() {
        SecretRedactor redactor = mock(SecretRedactor.class);
        router = new ToolProgressRouter(name -> CLASSES.getOrDefault(name, AccessClass.EXECUTE), redactor);
        when(redactor.redact(anyString())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void theToolsTheModelAsksForAreCountedByClassEvenWhenTheChatShowsNoToolProgress() {
        ToolProgressTurn turn = router.begin("conv", null);

        router.onRunnerModelResponse(responseAsking("conv", "readNote", "createNote", "deleteNote", "readNote"));

        TurnWork work = turn.work();
        assertEquals(4, work.calls());
        assertEquals(2, work.changing());
        assertEquals("deleteNote", work.lastChanging());
        assertEquals(AccessClass.DELETE, work.highest());
        assertTrue(work.mayHaveChangedSomething());
    }

    @Test
    void theMostConsequentialClassWinsWhateverTheOrderOfTheRequests() {
        ToolProgressTurn turn = router.begin("conv", null);

        router.onAgentModelResponse(responseAsking("conv", "runScript", "createNote", "readNote"));

        assertEquals(AccessClass.EXECUTE, turn.work().highest());
    }

    @Test
    void aTurnThatOnlyReadIsNotAChange() {
        ToolProgressTurn turn = router.begin("conv", null);

        router.onRunnerModelResponse(responseAsking("conv", "readNote", "readNote"));

        TurnWork work = turn.work();
        assertEquals(2, work.calls());
        assertFalse(work.mayHaveChangedSomething());
        assertEquals(AccessClass.READ, work.highest());
    }

    @Test
    void aToolNobodyClassifiedCountsAsExecute() {
        ToolProgressTurn turn = router.begin("conv", null);

        router.onRunnerModelResponse(responseAsking("conv", "fromARemoteServer"));

        assertEquals(AccessClass.EXECUTE, turn.work().highest());
        assertTrue(turn.work().mayHaveChangedSomething());
    }

    @Test
    void anotherConversationsRequestsAreNotCounted() {
        ToolProgressTurn turn = router.begin("conv", null);

        router.onRunnerModelResponse(responseAsking("other", "createNote"));

        assertEquals(TurnWork.NONE, turn.work());
    }

    private static AiServiceResponseReceivedEvent responseAsking(String memoryId, String... tools) {
        List<ToolExecutionRequest> requests = new ArrayList<>();
        for (int i = 0; i < tools.length; i++) {
            requests.add(ToolExecutionRequest.builder().id("id-" + i).name(tools[i]).arguments("{}").build());
        }
        AiMessage ai = AiMessage.builder().toolExecutionRequests(requests).build();
        return AiServiceResponseReceivedEvent.builder()
                .invocationContext(InvocationContext.builder().chatMemoryId(memoryId).build())
                .request(ChatRequest.builder().messages(UserMessage.from("hi")).build())
                .response(ChatResponse.builder().aiMessage(ai).build())
                .build();
    }
}
