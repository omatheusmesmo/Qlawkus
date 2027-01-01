package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;

/** A daily window in the owner's time. The start belongs to it and the end does not; it may cross midnight. */
record QuietHours(LocalTime start, LocalTime end, ZoneId zone) {

    /** The window, or nothing when neither time is given. A window that makes no sense stops the start of the agent. */
    static Optional<QuietHours> of(Optional<String> start, Optional<String> end, ZoneId zone) {
        if (start.isEmpty() && end.isEmpty()) {
            return Optional.empty();
        }
        LocalTime from = time("start", start);
        LocalTime until = time("end", end);
        if (from.equals(until)) {
            throw new IllegalArgumentException("qlawkus.messaging.quiet-hours.start and .end are the same time, " + from);
        }
        return Optional.of(new QuietHours(from, until, zone));
    }

    boolean covers(Instant moment) {
        LocalTime time = moment.atZone(zone).toLocalTime();
        boolean started = !time.isBefore(start);
        boolean ended = !time.isBefore(end);
        return start.isBefore(end) ? started && !ended : started || !ended;
    }

    /** The first end of the window after the moment. */
    Instant endAfter(Instant moment) {
        ZonedDateTime now = moment.atZone(zone);
        ZonedDateTime today = now.toLocalDate().atTime(end).atZone(zone);
        return (today.isAfter(now) ? today : now.toLocalDate().plusDays(1).atTime(end).atZone(zone)).toInstant();
    }

    private static LocalTime time(String name, Optional<String> value) {
        String property = "qlawkus.messaging.quiet-hours." + name;
        String text = value.orElseThrow(() -> new IllegalArgumentException(
                property + " is missing: quiet hours need a start and an end"));
        try {
            return LocalTime.parse(text.strip());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException(property + " must be a time such as 22:00, and is " + text, e);
        }
    }
}
