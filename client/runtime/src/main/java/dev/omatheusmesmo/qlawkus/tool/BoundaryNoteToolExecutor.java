package dev.omatheusmesmo.qlawkus.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Author;
import dev.omatheusmesmo.qlawkus.tool.BoundaryNotes.Note;

/**
 * Puts the {@link BoundaryNotes} that wait for a conversation after the result of the tool call it just made, in one block
 * for each author.
 *
 * <p>
 * Neither the result nor a note can imitate one of those blocks. The result keeps the other blocks it holds, such as the
 * one around a page someone else wrote, because the guards of the next calls look for it.
 */
final class BoundaryNoteToolExecutor implements ToolExecutor {

    private static final String RESULT = "tool-result";

    private static final Pattern NOTE_MARKER = Pattern.compile("<\\s*(/?)\\s*(" + RESULT + "|"
            + Arrays.stream(Author.values()).map(Author::element).collect(Collectors.joining("|")) + ")",
            Pattern.CASE_INSENSITIVE);

    private final ToolExecutor delegate;
    private final Iterable<BoundaryNotes> sources;

    BoundaryNoteToolExecutor(ToolExecutor delegate, Iterable<BoundaryNotes> sources) {
        this.delegate = delegate;
        this.sources = sources;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        String result = delegate.execute(request, memoryId);
        List<Note> notes = waitingFor(memoryId);
        return notes.isEmpty() ? result : withNotes(result, notes);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        ToolExecutionResult result = delegate.executeWithContext(request, context);
        List<Note> notes = waitingFor(context.chatMemoryId());
        if (notes.isEmpty()) {
            return result;
        }
        return ToolExecutionResult.builder()
                .isError(result.isError())
                .resultText(withNotes(result.resultText(), notes))
                .attributes(result.attributes())
                .build();
    }

    private List<Note> waitingFor(Object memoryId) {
        if (memoryId == null) {
            return List.of();
        }
        List<Note> notes = new ArrayList<>();
        for (BoundaryNotes source : sources) {
            notes.addAll(source.drain(memoryId.toString()));
        }
        return notes;
    }

    private static String withNotes(String result, List<Note> notes) {
        StringBuilder text = new StringBuilder();
        text.append('<').append(RESULT).append(">\n")
                .append(result == null ? "" : NOTE_MARKER.matcher(result).replaceAll("[$1$2"))
                .append("\n</").append(RESULT).append('>');
        for (Author author : Author.values()) {
            List<Note> written = notes.stream().filter(note -> note.author() == author).toList();
            if (!written.isEmpty()) {
                text.append("\n\n<").append(author.element()).append(">\n").append(author.introduction()).append('\n');
                written.forEach(note -> text.append("- ").append(UntrustedFrame.defuse(note.text())).append('\n'));
                text.append("</").append(author.element()).append('>');
            }
        }
        return text.toString();
    }
}
