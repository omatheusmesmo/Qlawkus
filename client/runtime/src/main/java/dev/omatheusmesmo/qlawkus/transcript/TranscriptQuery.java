package dev.omatheusmesmo.qlawkus.transcript;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;

import dev.omatheusmesmo.qlawkus.store.TranscriptScan;

/**
 * What to look for in past conversations. Every part is optional. {@code from} and {@code to} are days in {@code zone},
 * and both are part of the range.
 *
 * @param role {@code user} or {@code assistant}
 */
public record TranscriptQuery(String text, LocalDate from, LocalDate to, ZoneId zone, String session, String role) {

    public static final int MAX_TEXT = 200;
    static final String USER = "user";
    static final String ASSISTANT = "assistant";
    private static final Set<String> ROLES = Set.of(USER, ASSISTANT);

    public TranscriptQuery {
        text = given(text);
        session = given(session);
        role = given(role);
        if (text != null && text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("The search text has at most " + MAX_TEXT + " characters");
        }
        if (role != null && !ROLES.contains(role)) {
            throw new IllegalArgumentException("role must be " + USER + " or " + ASSISTANT);
        }
        if (from != null && to != null && to.isBefore(from)) {
            throw new IllegalArgumentException("to must not be before from");
        }
    }

    /** Reads what a request says. A zone that is not given is the default one. */
    public static TranscriptQuery of(String text, String from, String to, String zone, ZoneId defaultZone, String session,
            String role) {
        return new TranscriptQuery(text, day("from", from), day("to", to), zone(zone, defaultZone), session, role);
    }

    TranscriptScan scan(boolean oldestFirst, TranscriptScan.Position after) {
        return new TranscriptScan(from == null ? null : startOf(from), to == null ? null : startOf(to.plusDays(1)), session,
                oldestFirst, after);
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone).toInstant();
    }

    private static LocalDate day(String name, String text) {
        if (given(text) == null) {
            return null;
        }
        try {
            LocalDate day = LocalDate.parse(text.strip());
            if (day.getYear() < 1 || day.getYear() > 9998) {
                throw new DateTimeException("No such year in a conversation");
            }
            return day;
        } catch (DateTimeException unreadable) {
            throw new IllegalArgumentException(name + " must be a day such as 2026-12-31", unreadable);
        }
    }

    private static ZoneId zone(String text, ZoneId defaultZone) {
        try {
            return given(text) == null ? defaultZone : ZoneId.of(text.strip());
        } catch (DateTimeException unknown) {
            throw new IllegalArgumentException("zone must be a time zone such as America/Sao_Paulo", unknown);
        }
    }

    private static String given(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
