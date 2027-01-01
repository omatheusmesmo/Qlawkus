package dev.omatheusmesmo.qlawkus.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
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
        return notes.isEmpty() ? withoutImitations(result) : withNotes(result, notes);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        ToolExecutionResult result = delegate.executeWithContext(request, context);
        List<Note> notes = waitingFor(context.chatMemoryId());
        String before = result.resultText();
        String after = notes.isEmpty() ? withoutImitations(before) : withNotes(before, notes);
        if (Objects.equals(before, after)) {
            return result;
        }
        return ToolExecutionResult.builder()
                .isError(result.isError())
                .resultText(after)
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

    /** A page or a file can hold a copy of a whole block, which would pass for a note that somebody left. */
    private static String withoutImitations(String result) {
        return Arrays.stream(Author.values()).anyMatch(author -> author.extractBlock(result).isPresent())
                ? defused(result)
                : result;
    }

    private static String defused(String result) {
        return NOTE_MARKER.matcher(result).replaceAll("[$1$2");
    }

    private static String withNotes(String result, List<Note> notes) {
        StringBuilder text = new StringBuilder();
        text.append('<').append(RESULT).append(">\n")
                .append(result == null ? "" : defused(result))
                .append("\n</").append(RESULT).append('>');
        for (Author author : Author.values()) {
            List<Note> written = notes.stream().filter(note -> note.author() == author).toList();
            if (!written.isEmpty()) {
                text.append("\n\n").append(author.block(written));
            }
        }
        return text.toString();
    }
}
