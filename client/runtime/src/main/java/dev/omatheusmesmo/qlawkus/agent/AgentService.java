package dev.omatheusmesmo.qlawkus.agent;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.ActiveMemoryAugmentor;
import dev.omatheusmesmo.qlawkus.cognition.ClearContextTool;
import dev.omatheusmesmo.qlawkus.cognition.ManageSkillTool;
import dev.omatheusmesmo.qlawkus.cognition.RememberFactTool;
import dev.omatheusmesmo.qlawkus.cognition.SearchMemoriesTool;
import dev.omatheusmesmo.qlawkus.cognition.SearchTranscriptsTool;
import dev.omatheusmesmo.qlawkus.cognition.SoulEngine;
import dev.omatheusmesmo.qlawkus.cognition.ViewSkillTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProviderSupplier;
import dev.omatheusmesmo.qlawkus.tool.QlawToolSearchStrategySupplier;
import io.quarkiverse.langchain4j.RegisterAiService;
import io.quarkiverse.langchain4j.runtime.aiservice.ChatEvent;
import io.smallrye.mutiny.Multi;

/**
 * Never annotate {@code chat()}/{@code chatSync()} with {@code @Retry}, {@code @CircuitBreaker} or
 * {@code @Fallback}, even though quarkus-langchain4j's own fault-tolerance guide shows exactly that
 * pattern. On a method with {@code tools}, those annotations protect the whole ReAct loop, so a
 * transient failure on a later turn re-runs tool calls that already succeeded on an earlier one -
 * silently duplicating any side effect (see quarkiverse/quarkus-langchain4j#2744, reproduced against
 * the upstream source before filing). Retry/circuit-breaker/fallback belongs on the underlying
 * {@code ChatModel}/{@code StreamingChatModel} instead, where a retry only replays the one failed
 * model call - see {@link dev.omatheusmesmo.qlawkus.model.PrimaryChatGuard}.
 */
@RegisterAiService(systemMessageProviderSupplier = SoulEngine.class, tools = { SearchMemoriesTool.class,
        SearchTranscriptsTool.class, RememberFactTool.class,
        ClearContextTool.class, ViewSkillTool.class,
        ManageSkillTool.class }, toolProviderSupplier = QlawToolProviderSupplier.class, toolSearchStrategySupplier = QlawToolSearchStrategySupplier.class, retrievalAugmentor = ActiveMemoryAugmentor.class, maxSequentialToolInvocations = AgentToolLimits.MAX_SEQUENTIAL_TOOL_INVOCATIONS, toolHallucinationStrategy = UnknownToolResult.class)
@ApplicationScoped
@Logged
public interface AgentService {

    Multi<String> chat(@MemoryId String conversationId, @UserMessage String message);

    Multi<ChatEvent> chatEvents(@MemoryId String conversationId, @UserMessage String message);

    /** The same turn with {@code parameters} on every model call it makes. */
    Multi<ChatEvent> chatEvents(@MemoryId String conversationId, @UserMessage String message,
            ChatRequestParameters parameters);

    String chatSync(@MemoryId String conversationId, @UserMessage String message);

    /** The same turn with {@code parameters} on every model call it makes. */
    String chatSync(@MemoryId String conversationId, @UserMessage String message, ChatRequestParameters parameters);
}
