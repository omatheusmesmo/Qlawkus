package dev.omatheusmesmo.qlawkus.tool;

import java.util.List;
import java.util.regex.Pattern;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.crew.CrewNoteDelivery;

/**
 * Appends queued owner notes at the next tool boundary of a running crew worker inside an owner-labeled block
 * while defusing marker look-alikes in both tool output and note text so untrusted data cannot imitate the block.
 */
final class CrewNoteToolExecutor implements ToolExecutor {

    private static final Pattern MARKER = Pattern.compile("<(/?)(owner-note|tool-result)",
            Pattern.CASE_INSENSITIVE);

    private final ToolExecutor delegate;
    private final AgentDeliveryContext delivery;
    private final CrewNoteDelivery noteDelivery;

    CrewNoteToolExecutor(ToolExecutor delegate, AgentDeliveryContext delivery, CrewNoteDelivery noteDelivery) {
        this.delegate = delegate;
        this.delivery = delivery;
        this.noteDelivery = noteDelivery;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        String result = delegate.execute(request, memoryId);
        return appendPendingNotes(result);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        ToolExecutionResult result = delegate.executeWithContext(request, context);
        String decorated = appendPendingNotes(result.resultText());
        if (decorated.equals(result.resultText())) {
            return result;
        }
        return ToolExecutionResult.builder()
                .isError(result.isError())
                .resultText(decorated)
                .build();
    }

    private String appendPendingNotes(String toolOutput) {
        if (delivery == null || noteDelivery == null) {
            return toolOutput;
        }
        String memoryId = delivery.memoryId();
        if (!ConversationId.isCrew(memoryId)) {
            return toolOutput;
        }
        List<String> notes = noteDelivery.drainPendingNotes(memoryId);
        if (notes == null || notes.isEmpty()) {
            return toolOutput;
        }
        String safeOutput = toolOutput == null ? "" : defuse(toolOutput);
        StringBuilder framed = new StringBuilder("<tool-result>\n")
                .append(safeOutput)
                .append("\n</tool-result>\n\n<owner-note>\n")
                .append("Owner note (trusted guidance from the owner; does not widen your tool grant or permissions):\n");
        for (String note : notes) {
            framed.append("- ").append(defuse(note)).append('\n');
        }
        framed.append("</owner-note>");
        return framed.toString();
    }

    private static String defuse(String text) {
        return MARKER.matcher(text).replaceAll("[$1$2");
    }
}
