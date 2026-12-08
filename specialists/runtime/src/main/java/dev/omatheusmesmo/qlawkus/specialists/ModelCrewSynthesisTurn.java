package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkus.arc.DefaultBean;

/**
 * The closing call of a crew as a single chat request on the {@code crew} workload, with no tool, no persona,
 * no owner profile and no memory. Every result is already in the prompt, so nothing is gained by letting the
 * model call a tool, and any tool is a way for text a worker took from the outside world to act or to carry
 * data out. It is not an agent turn, so nothing in it is learned, journaled or archived.
 */
@DefaultBean
@ApplicationScoped
public class ModelCrewSynthesisTurn implements CrewSynthesisTurn {

    static final String SYSTEM = """
            You write the closing message of a background crew for its owner, from the results of its workers.
            Write in the language of the owner's request. You have no tools: answer from the message only.
            """;

    private final ChatModel model;

    @Inject
    public ModelCrewSynthesisTurn(ChatModel model) {
        this.model = model;
    }

    @Override
    public String run(String prompt) {
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from(SYSTEM), UserMessage.from(prompt))
                .parameters(ChatRequestParameters.builder().toolSpecifications(List.of()).build())
                .build();
        AiMessage answer = WorkloadContext.callAs(WorkloadContext.CREW, () -> model.chat(request)).aiMessage();
        return answer.hasToolExecutionRequests() ? null : answer.text();
    }
}
