package dev.omatheusmesmo.qlawkus.export;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.ListBlock;
import org.commonmark.node.Node;
import org.commonmark.node.Paragraph;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.text.TextContentRenderer;

/**
 * The statements in the memory file of another agent: each item of a list and each paragraph, with the heading it is
 * under, or each entry when the file separates them with a {@code §} on a line of its own. No model takes part, so the
 * same file always has the same statements.
 */
final class MarkdownFacts {

    private static final Parser PARSER = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build();
    private static final TextContentRenderer PLAIN = TextContentRenderer.builder().build();
    private static final String FRONT_MATTER = "---";
    private static final String SEPARATOR = "§";

    /** @param text what it says, or empty when a statement cannot be made of what is there */
    record Found(int line, String text) {
    }

    private final String markdown;
    private final List<Found> found = new ArrayList<>();
    private String heading = "";

    private MarkdownFacts(String markdown) {
        this.markdown = markdown;
    }

    static List<Found> read(String text) {
        List<String> lines = withoutFrontMatter(text.lines().toList());
        if (lines.stream().anyMatch(line -> line.strip().equals(SEPARATOR))) {
            return entries(lines);
        }
        MarkdownFacts facts = new MarkdownFacts(String.join("\n", lines));
        children(PARSER.parse(facts.markdown)).forEach(facts::block);
        return facts.found;
    }

    /** The lines stay where they are, so that each statement still has the number of its line in the file. */
    private static List<String> withoutFrontMatter(List<String> lines) {
        int end = lines.isEmpty() || !lines.getFirst().equals(FRONT_MATTER) ? -1
                : lines.subList(1, lines.size()).indexOf(FRONT_MATTER) + 1;
        return end < 1 ? lines
                : Stream.concat(Collections.nCopies(end + 1, "").stream(), lines.stream().skip(end + 1)).toList();
    }

    private static List<Found> entries(List<String> lines) {
        List<Found> found = new ArrayList<>();
        List<String> entry = new ArrayList<>();
        for (int i = 0; i <= lines.size(); i++) {
            if (i < lines.size() && !lines.get(i).strip().equals(SEPARATOR)) {
                entry.add(lines.get(i));
                continue;
            }
            String text = String.join("\n", entry);
            if (!text.isBlank()) {
                int blank = (int) entry.stream().takeWhile(String::isBlank).count();
                found.add(new Found(i - entry.size() + blank + 1, text.strip()));
            }
            entry.clear();
        }
        return found;
    }

    private void block(Node block) {
        switch (block) {
            case Heading title -> heading = title.getLevel() == 1 ? "" : PLAIN.render(title).strip() + ": ";
            case ListBlock list -> children(list).forEach(item -> add(item, statement(item)));
            case Paragraph paragraph -> add(paragraph, source(paragraph));
            case ThematicBreak _ -> {
            }
            case HtmlBlock html when html.getLiteral().startsWith("<!--") -> {
            }
            default -> found.add(new Found(line(block), ""));
        }
    }

    private void add(Node node, String text) {
        if (text == null) {
            found.add(new Found(line(node), ""));
        } else if (!text.isEmpty()) {
            found.add(new Found(line(node), heading + text));
        }
    }

    /** The item with what is nested in it, or {@code null} when something in it is no text. */
    private String statement(Node item) {
        StringBuilder text = new StringBuilder();
        for (Node child : children(item)) {
            String more = switch (child) {
                case Paragraph paragraph -> source(paragraph);
                case ListBlock list -> nested(list);
                default -> null;
            };
            if (more == null) {
                return null;
            }
            if (child instanceof ListBlock && !text.isEmpty() && text.charAt(text.length() - 1) != ':') {
                text.append(':');
            }
            text.append(text.isEmpty() ? "" : " ").append(more);
        }
        return text.toString().strip();
    }

    private String nested(ListBlock list) {
        List<String> items = children(list).stream().map(this::statement).toList();
        return items.contains(null) ? null : String.join("; ", items);
    }

    private String source(Node paragraph) {
        return paragraph.getSourceSpans().stream()
                .map(span -> markdown.substring(span.getInputIndex(), span.getInputIndex() + span.getLength()).strip())
                .collect(Collectors.joining(" "));
    }

    private static int line(Node node) {
        return node.getSourceSpans().getFirst().getLineIndex() + 1;
    }

    private static List<Node> children(Node parent) {
        List<Node> children = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            children.add(child);
        }
        return children;
    }
}
