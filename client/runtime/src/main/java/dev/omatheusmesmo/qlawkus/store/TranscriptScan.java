package dev.omatheusmesmo.qlawkus.store;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Which messages of past conversations to walk through, and in which order. {@code from} is part of the range and
 * {@code before} is not. A message saved without a date counts as the oldest and is in no range.
 *
 * <p>
 * Dates are compared as the text they were saved as, so a database orders them as the files do without reading each of
 * them. That is right because they are all in UTC and start with the year, once the {@code Z} at their end is left out: it
 * comes after the point of a fraction, so a whole second would follow its own fractions.
 *
 * @param session only the messages of this conversation, or of every one when it is {@code null}
 * @param after where an earlier walk stopped, or {@code null} to start from the first message
 */
public record TranscriptScan(Instant from, Instant before, String session, boolean oldestFirst, Position after) {

    /** What a date looks like, also as a PostgreSQL regular expression. */
    public static final String DATE = "^\\d\\d\\d\\d-\\d\\d-\\d\\dT.*Z$";

    private static final Pattern DATED = Pattern.compile(DATE);
    private static final Comparator<Position> OLDEST_FIRST = Comparator.comparing(Position::sorted)
            .thenComparing(Position::key);

    /**
     * The place of a message in the order of the store that keeps it.
     *
     * @param at the date it was saved with, or an empty text
     */
    public record Position(String at, String key) {

        /** The date as it is compared. */
        public String sorted() {
            return TranscriptScan.sorted(at);
        }
    }

    /** A message as it was saved, with the role in front of the text. */
    public record Message(Position position, String session, String origin, String text) {
    }

    public String lowest() {
        return from == null ? null : sorted(from.toString());
    }

    public String highest() {
        return before == null ? null : sorted(before.toString());
    }

    private static String sorted(String date) {
        return date.endsWith("Z") ? date.substring(0, date.length() - 1) : date;
    }

    /** Whether undated messages are left out. */
    public boolean ranged() {
        return from != null || before != null;
    }

    /** The date a message was saved with, or an empty text when there is none that can be read. */
    public static String at(Map<String, String> metadata) {
        return Stream.of(FactStore.STORED_AT, FactListing.CREATED_AT).map(metadata::get)
                .filter(date -> date != null && DATED.matcher(date).matches()).findFirst().orElse("");
    }

    /** Walks messages that are all in memory. */
    public void walk(Stream<Message> messages, Predicate<Message> reader) {
        Comparator<Position> order = oldestFirst ? OLDEST_FIRST : OLDEST_FIRST.reversed();
        List<Message> walked = messages.filter(message -> inRange(message.position().sorted()))
                .filter(message -> session == null || session.equals(message.session()))
                .filter(message -> after == null || order.compare(message.position(), after) > 0)
                .sorted(Comparator.comparing(Message::position, order)).toList();
        for (Message message : walked) {
            if (!reader.test(message)) {
                return;
            }
        }
    }

    private boolean inRange(String date) {
        return !ranged() || !date.isEmpty() && (from == null || date.compareTo(lowest()) >= 0)
                && (before == null || date.compareTo(highest()) < 0);
    }
}
