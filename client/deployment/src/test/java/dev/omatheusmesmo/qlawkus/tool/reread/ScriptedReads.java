package dev.omatheusmesmo.qlawkus.tool.reread;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;

/**
 * One conversation driven the way the tool loop drives it, without a model: each call runs through the real tool
 * chain, its result goes into the real chat memory, and the context of the next request is read back from it.
 */
public final class ScriptedReads {

    public static final String POINTER = "identical to the result of an earlier readFile";
    public static final String GONE = "no longer shown in full";

    private final ToolExecutor readFile;
    private final ChatMemory memory;
    private final String conversation;

    public ScriptedReads(QlawToolProvider tools, ChatMemoryProvider memories, String conversation) {
        this.readFile = tools.provideTools(new ToolProviderRequest(conversation, UserMessage.from("read")))
                .toolExecutorByName("readFile");
        this.memory = memories.get(conversation);
        this.conversation = conversation;
        memory.add(UserMessage.from("Work on the files"));
        memory.messages();
    }

    static String newConversation() {
        return "reread-" + UUID.randomUUID();
    }

    public String read(String path) {
        return call("{\"path\":\"" + path + "\"}");
    }

    String read(String path, int offset, int limit) {
        return call("{\"path\":\"" + path + "\",\"offset\":" + offset + ",\"limit\":" + limit + "}");
    }

    public String call(String arguments) {
        ToolExecutionRequest request = ToolExecutionRequest.builder().id(UUID.randomUUID().toString())
                .name("readFile").arguments(arguments).build();
        InvocationContext context = InvocationContext.builder().chatMemoryId(conversation).build();
        ToolExecutionResult result = readFile.executeWithContext(request, context);
        memory.add(AiMessage.from(request));
        memory.add(ToolExecutionResultMessage.builder().id(request.id()).toolName(request.name())
                .contents(result.resultContents()).isError(result.isError()).attributes(result.attributes()).build());
        memory.messages();
        return result.resultText();
    }

    public void otherTool(String output) {
        ToolExecutionRequest request = ToolExecutionRequest.builder().id(UUID.randomUUID().toString())
                .name("fetchUrl").arguments("{\"url\":\"" + UUID.randomUUID() + "\"}").build();
        memory.add(AiMessage.from(request));
        memory.add(ToolExecutionResultMessage.from(request, output));
        memory.messages();
    }

    public String context() {
        return texts(memory.messages());
    }

    public ChatMemory memory() {
        return memory;
    }

    static String texts(List<ChatMessage> messages) {
        return messages.stream().filter(ToolExecutionResultMessage.class::isInstance)
                .map(message -> ((ToolExecutionResultMessage) message).text()).collect(Collectors.joining("\n"));
    }
}
