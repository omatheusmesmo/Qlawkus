package dev.omatheusmesmo.qlawkus.transcript;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.dto.TranscriptHit;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;

/**
 * Writes the conversations of a range of days as one Markdown document, oldest message first. What was said goes in a
 * fenced block, so that nothing in it is read as part of the document.
 */
@ApplicationScoped
public class TranscriptExport {

    public static final int MAX_DAYS = 366;
    static final int MAX_MESSAGES = 10_000;
    static final int MAX_BYTES = 20 * 1024 * 1024;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final Pattern FENCES = Pattern.compile("`{3,}");

    private final TranscriptArchive archive;

    @Inject
    TranscriptExport(TranscriptArchive archive) {
        this.archive = archive;
    }

    /** @throws IllegalArgumentException when the range is open or too long, or the search has no word in it */
    public void check(TranscriptQuery query) {
        if (query.from() == null || query.to() == null) {
            throw new IllegalArgumentException("from and to are required");
        }
        if (ChronoUnit.DAYS.between(query.from(), query.to()) >= MAX_DAYS) {
            throw new IllegalArgumentException("The range must have at most " + MAX_DAYS + " days");
        }
        TranscriptMatcher.of(query.text());
    }

    public void write(TranscriptQuery query, OutputStream out) throws IOException {
        Document document = new Document(query, out);
        document.write("# Conversations from " + query.from() + " to " + query.to() + "\n\nTimes are in " + query.zone()
                + ". A message that was said again word for word in the same or another conversation is here once, "
                + "where it was first said.\n");
        try {
            archive.read(query, document::add);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        if (document.messages == 0) {
            document.write("\nThere is no message in these days.\n");
        }
        out.flush();
    }

    private static final class Document {

        private final TranscriptQuery query;
        private final OutputStream out;
        private LocalDate day;
        private int messages;
        private long bytes;

        private Document(TranscriptQuery query, OutputStream out) {
            this.query = query;
            this.out = out;
        }

        private boolean add(TranscriptHit hit) {
            if (hit.at() == null) {
                return true;
            }
            ZonedDateTime at = hit.at().atZone(query.zone());
            String heading = at.toLocalDate().equals(day) ? "" : "\n## " + at.toLocalDate() + "\n";
            String message = heading + "\n### " + TIME.format(at) + " " + speaker(hit) + "\n\n" + fenced(hit.text());
            try {
                if (messages == MAX_MESSAGES || bytes + message.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                    write("\nThis document was cut here, after " + messages
                            + " messages. Export the days from " + at.toLocalDate() + " to read the rest.\n");
                    return false;
                }
                write(message);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            day = at.toLocalDate();
            messages++;
            return true;
        }

        private void write(String text) throws IOException {
            byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
            out.write(encoded);
            bytes += encoded.length;
        }
    }

    private static String speaker(TranscriptHit hit) {
        return (TranscriptQuery.USER.equals(hit.role()) ? "Owner" : "Agent") + " in `" + hit.sessionId() + "`"
                + (FactOrigin.EXTERNAL.value().equals(hit.origin()) ? " (from outside content)" : "");
    }

    private static String fenced(String text) {
        int longest = FENCES.matcher(text).results().map(MatchResult::group).mapToInt(String::length).max().orElse(2);
        String fence = "`".repeat(longest + 1);
        return fence + "text\n" + text + "\n" + fence + "\n";
    }
}
