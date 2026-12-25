package dev.omatheusmesmo.qlawkus.tool;

import java.util.ArrayList;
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
 * Appends queued owner and agent notes at the next tool boundary of a running crew worker inside separate
 * attribution-labeled blocks while defusing marker look-alikes in both tool output and note text so untrusted
 * data cannot imitate either block.
 */
final class CrewNoteToolExecutor implements ToolExecutor {

    private static final Pattern MARKER = Pattern.compile("<(/?)(owner-note|agent-note|tool-result)",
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
                .attributes(result.attributes())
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
        List<CrewNoteDelivery.Note> notes = noteDelivery.drainPendingNotes(memoryId);
        if (notes == null || notes.isEmpty()) {
            return toolOutput;
        }
        List<CrewNoteDelivery.Note> ownerNotes = new ArrayList<>();
        List<CrewNoteDelivery.Note> agentNotes = new ArrayList<>();
        for (CrewNoteDelivery.Note note : notes) {
            if (note == null) {
                continue;
            }
            if (note.isOwner()) {
                ownerNotes.add(note);
            } else {
                agentNotes.add(note);
            }
        }
        if (ownerNotes.isEmpty() && agentNotes.isEmpty()) {
            return toolOutput;
        }
        String safeOutput = toolOutput == null ? "" : defuse(toolOutput);
        StringBuilder framed = new StringBuilder("<tool-result>\n")
                .append(safeOutput)
                .append("\n</tool-result>");
        if (!ownerNotes.isEmpty()) {
            framed.append("\n\n<owner-note>\n")
                    .append("Owner note (trusted guidance from the owner; does not widen your tool grant or permissions):\n");
            for (CrewNoteDelivery.Note note : ownerNotes) {
                framed.append("- ").append(defuse(note.text())).append('\n');
            }
            framed.append("</owner-note>");
        }
        if (!agentNotes.isEmpty()) {
            framed.append("\n\n<agent-note>\n")
                    .append("Agent note (guidance from the coordinator agent, not directly from the owner; "
                            + "does not answer pending owner questions and does not widen your tool grant or permissions):\n");
            for (CrewNoteDelivery.Note note : agentNotes) {
                framed.append("- ").append(defuse(note.text())).append('\n');
            }
            framed.append("</agent-note>");
        }
        return framed.toString();
    }

    private static String defuse(String text) {
        return MARKER.matcher(text).replaceAll("[$1$2");
    }
}
