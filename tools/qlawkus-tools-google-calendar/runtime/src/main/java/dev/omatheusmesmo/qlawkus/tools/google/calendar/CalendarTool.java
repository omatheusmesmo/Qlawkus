package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;

import org.eclipse.microprofile.rest.client.inject.RestClient;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.Logged;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiDiagnostics;
import dev.omatheusmesmo.qlawkus.tools.google.auth.GoogleApiExecutor;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.CalendarEvent;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.CalendarEventAttendee;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.CalendarEventList;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.CalendarEventPatch;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.ConferenceData;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.EventDateTime;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.FreeBusyRequest;
import dev.omatheusmesmo.qlawkus.tools.google.calendar.model.FreeBusyResponse;
import io.quarkus.arc.NoClassInterceptors;
import io.quarkus.logging.Log;

@QlawTool
@ApplicationScoped
@Logged
public class CalendarTool implements ApprovalSummary, ConditionalTool {

    private static final DateTimeFormatter RFC3339 = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");

    private static final String NOTIFY_GUESTS = "all";

    private static final int CONFERENCE_DATA_VERSION = 1;

    private static final String MEET_SOLUTION = "hangoutsMeet";

    private static final Pattern PLAIN_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private static final int MAX_RECURRENCE_LINES = 5;

    private static final int MAX_ECHOED_LINE = 80;

    private static final String RRULE_PREFIX = "RRULE:";

    private static final List<String> RECURRENCE_PREFIXES = List.of(RRULE_PREFIX, "EXRULE:", "RDATE:", "EXDATE:");

    private static final String BYDAY_PREFIX = "BYDAY=";

    private static final String BYMONTHDAY_PREFIX = "BYMONTHDAY=";

    private static final String BYSETPOS_PREFIX = "BYSETPOS=";

    private static final int MAX_LISTED_INSTANCES = 250;

    private static final DateTimeFormatter WEEKDAY_DATE = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd", Locale.ENGLISH);

    private static final DateTimeFormatter WEEKDAY_TIME = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm", Locale.ENGLISH);

    private static final Map<String, DayOfWeek> DAYS_BY_CODE = Arrays.stream(DayOfWeek.values())
            .collect(Collectors.toMap(day -> day.name().substring(0, 2), day -> day));

    private final GoogleCalendarConfig config;
    private final GoogleCalendarRestClient calendarClient;
    private final TimezoneNormalizer timezoneNormalizer;
    private final GoogleApiExecutor apiExecutor;

    @Inject
    public CalendarTool(GoogleCalendarConfig config, @RestClient GoogleCalendarRestClient calendarClient,
            TimezoneNormalizer timezoneNormalizer, GoogleApiExecutor apiExecutor) {
        this.config = config;
        this.calendarClient = calendarClient;
        this.timezoneNormalizer = timezoneNormalizer;
        this.apiExecutor = apiExecutor;
    }

    @Override
    @NoClassInterceptors
    public boolean isUsable() {
        return apiExecutor.connected();
    }

    @Tool("List upcoming Google Calendar events for the next N days. Returns event summary, time, location and attendees.")
    public String listEvents(int days) {
        if (days <= 0) {
            days = config.defaultDaysRange();
        }

        String timeMin = OffsetDateTime.now(ZoneOffset.UTC).format(RFC3339);
        String timeMax = LocalDate.now(ZoneOffset.UTC)
                .plusDays(days)
                .atTime(23, 59, 59)
                .atOffset(ZoneOffset.UTC)
                .format(RFC3339);

        try {
            List<CalendarEvent> events = new ArrayList<>();
            String pageToken = null;
            do {
                String token = pageToken;
                CalendarEventList page = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                        () -> calendarClient.listEvents(
                                config.calendarId(),
                                timeMin,
                                timeMax,
                                config.maxResults(),
                                "startTime",
                                true,
                                token));
                events.addAll(page.items());
                pageToken = page.nextPageToken();
            } while (pageToken != null && events.size() < MAX_LISTED_INSTANCES);

            if (events.isEmpty()) {
                return "No upcoming events found in the next " + days + " days.";
            }

            boolean cut = events.size() > MAX_LISTED_INSTANCES || pageToken != null;
            List<CalendarEvent> shown = events.subList(0, Math.min(events.size(), MAX_LISTED_INSTANCES));
            String listing = shown.stream()
                    .map(this::formatEvent)
                    .collect(Collectors.joining("\n---\n"));
            String notice = cut
                    ? "More events after " + weekdayDate(localDay(shown.getLast().start())) + ": narrow the range."
                    : null;
            return framed("event list", notice, listing);
        } catch (Exception e) {
            Log.errorf(e, "Failed to list Google Calendar events: %s", Problems.describe(e));
            return diagnoseFailure("list calendar events", e);
        }
    }

    @Tool("Create a Google Calendar event, once or repeating.")
    @ToolEgress(onlyWith = "attendeeEmails")
    public String createEvent(
            @P("Event title or summary") String summary,
            @P("Start time in ISO-8601 format, e.g. 2026-05-10T14:00:00-03:00, or a plain date such as 2026-05-10 for an all-day event") String startTime,
            @P("End time in ISO-8601 format, e.g. 2026-05-10T15:00:00-03:00. For an all-day event give plain dates; the end date is inclusive.") String endTime,
            @P(value = "Location of the event", required = false) String location,
            @P(value = "List of attendee email addresses", required = false) List<String> attendeeEmails,
            @P(value = "IANA time zone for the event, such as America/Sao_Paulo; defaults to the agent's time zone", required = false) String timeZone,
            @P(value = "Description of the event", required = false) String description,
            @P(value = "Add a Google Meet video link", required = false) Boolean addMeetLink,
            @P(value = "Recurrence rules as RFC 5545 lines, for example RRULE:FREQ=WEEKLY;BYDAY=MO,WE or RRULE:FREQ=MONTHLY;BYDAY=1FR;COUNT=6. Each line starts with RRULE:, EXRULE:, RDATE: or EXDATE:. Leave it out for a single event.", required = false) List<String> recurrence) {

        String zone = zoneOrDefault(timeZone);
        if (!isKnownZone(zone)) {
            return unknownZoneRefusal(zone);
        }
        boolean allDay = isPlainDate(startTime);
        if (allDay != isPlainDate(endTime)) {
            return "Use plain dates for both start and end (all-day) or date-times for both.";
        }

        List<String> recurrenceRules = recurrenceLines(recurrence);
        String recurrenceRefusal = recurrenceRefusal(recurrenceRules);
        if (recurrenceRefusal != null) {
            return recurrenceRefusal;
        }

        EventDateTime startDto;
        EventDateTime endDto;
        int shiftDays;
        try {
            if (allDay) {
                LocalDate firstDay = LocalDate.parse(startTime);
                LocalDate lastDay = LocalDate.parse(endTime);
                if (lastDay.isBefore(firstDay)) {
                    return "The end must not be before the start.";
                }
                shiftDays = daysToFirstMatch(recurrenceRules, firstDay);
                startDto = new EventDateTime(null, firstDay.plusDays(shiftDays).toString(), null);
                endDto = new EventDateTime(null, lastDay.plusDays(shiftDays + 1L).toString(), null);
            } else {
                OffsetDateTime start = OffsetDateTime.parse(startTime);
                OffsetDateTime end = OffsetDateTime.parse(endTime);
                shiftDays = daysToFirstMatch(recurrenceRules, start.toLocalDate());
                startDto = eventTime(start.plusDays(shiftDays), zone);
                endDto = eventTime(end.plusDays(shiftDays), zone);
            }
        } catch (DateTimeParseException e) {
            return "Could not read the time: use ISO-8601 with an offset, e.g. 2026-05-10T14:00:00-03:00, "
                    + "or plain dates, e.g. 2026-05-10, for an all-day event.";
        }

        List<CalendarEventAttendee> attendees = List.of();
        if (attendeeEmails != null && !attendeeEmails.isEmpty()) {
            attendees = attendeeEmails.stream()
                    .map(email -> new CalendarEventAttendee(email, null, null))
                    .toList();
        }

        boolean wantsMeet = Boolean.TRUE.equals(addMeetLink);
        ConferenceData conferenceData = wantsMeet
                ? new ConferenceData(new ConferenceData.CreateRequest(
                        UUID.randomUUID().toString(), new ConferenceData.SolutionKey(MEET_SOLUTION)))
                : null;
        Integer conferenceDataVersion = wantsMeet ? CONFERENCE_DATA_VERSION : null;

        CalendarEvent event = new CalendarEvent(
                null, summary, description, location, startDto, endDto, null, attendees, null, null, conferenceData,
                recurrenceRules, null);

        try {
            CalendarEvent created = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                    () -> calendarClient.createEvent(config.calendarId(), conferenceDataVersion, event));
            String notice = "Event created.";
            if (recurrenceRules != null) {
                notice += " Repeats: " + String.join("; ", recurrenceRules) + ".";
            }
            if (shiftDays > 0) {
                notice += " Starts " + weekdayDate(localDay(startDto)) + ", the first matching day.";
            }
            return framed("event " + created.id(), notice, formatEvent(created));
        } catch (Exception e) {
            Log.errorf(e, "Failed to create Google Calendar event: %s", Problems.describe(e));
            return diagnoseFailure("create calendar event", e);
        }
    }

    @Tool("Change an existing Google Calendar event. Call listEvents first for the event id and its current title. "
            + "An occurrence ID (shown by listEvents) changes only that occurrence; the series ID changes every occurrence. "
            + "Give only the fields to change; attendeeEmails replaces the whole guest list, and moving an event "
            + "needs both startTime and endTime. Guests are notified. The owner approves the change and sees "
            + "currentTitle, and the call is refused when it is not the title of that event.")
    @ToolEgress
    public String updateEvent(
            @P("An occurrence ID (shown by listEvents) changes only that occurrence; the series ID changes every occurrence.") String eventId,
            @P("The event's current title exactly as listEvents shows it") String currentTitle,
            @P(value = "New event title", required = false) String newTitle,
            @P(value = "New start time in ISO-8601 format, e.g. 2026-05-10T14:00:00-03:00", required = false) String startTime,
            @P(value = "New end time, in the same format", required = false) String endTime,
            @P(value = "New location", required = false) String location,
            @P(value = "New description", required = false) String description,
            @P(value = "The complete new list of guest email addresses", required = false) List<String> attendeeEmails,
            @P(value = "IANA time zone for startTime and endTime, such as America/Sao_Paulo; defaults to the agent's time zone", required = false) String timeZone) {

        boolean hasGuests = attendeeEmails != null && !attendeeEmails.isEmpty();
        boolean moves = startTime != null || endTime != null;
        if (newTitle == null && location == null && description == null && !hasGuests && !moves) {
            return "Nothing to change: give at least one of newTitle, startTime and endTime, location, "
                    + "description or attendeeEmails.";
        }
        if (moves && (startTime == null || endTime == null)) {
            return "To move an event give both startTime and endTime.";
        }

        EventDateTime startDto = null;
        EventDateTime endDto = null;
        if (moves) {
            String zone = zoneOrDefault(timeZone);
            if (!isKnownZone(zone)) {
                return unknownZoneRefusal(zone);
            }
            try {
                startDto = eventTime(startTime, zone);
                endDto = eventTime(endTime, zone);
            } catch (DateTimeParseException e) {
                return "Could not read the time: use ISO-8601 with an offset, e.g. 2026-05-10T14:00:00-03:00.";
            }
        }
        List<CalendarEventAttendee> guests = hasGuests
                ? attendeeEmails.stream().map(email -> new CalendarEventAttendee(email, null, null)).toList()
                : null;

        CalendarEventPatch patch = new CalendarEventPatch(newTitle, description, location, startDto, endDto, guests);
        List<String> changed = new ArrayList<>();
        if (newTitle != null) {
            changed.add("title");
        }
        if (moves) {
            changed.add("time");
        }
        if (location != null) {
            changed.add("location");
        }
        if (description != null) {
            changed.add("description");
        }
        if (hasGuests) {
            changed.add("guests");
        }

        try {
            String refusal = refusalFor(eventId, currentTitle, moves);
            if (refusal != null) {
                return refusal;
            }
            CalendarEvent updated = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                    () -> calendarClient.patchEvent(config.calendarId(), eventId, NOTIFY_GUESTS, patch));
            return framed("event " + eventId, "Event updated (changed: " + String.join(", ", changed) + ").",
                    formatEvent(updated));
        } catch (Exception e) {
            Log.errorf(e, "Failed to update Google Calendar event %s: %s", eventId, Problems.describe(e));
            return failureOrMissing(eventId, "update calendar event", e);
        }
    }

    @Tool("Cancel (delete) a Google Calendar event and notify its guests. Call listEvents first for the event id "
            + "and its current title. An occurrence ID (shown by listEvents) changes only that occurrence; the series ID "
            + "changes every occurrence. The owner approves the cancellation and sees currentTitle, and the call is "
            + "refused when it is not the title of that event.")
    public String deleteEvent(
            @P("An occurrence ID (shown by listEvents) changes only that occurrence; the series ID changes every occurrence.") String eventId,
            @P("The event's current title exactly as listEvents shows it") String currentTitle) {

        try {
            CalendarEvent existing = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                    () -> calendarClient.getEvent(config.calendarId(), eventId));
            String refusal = refusalFor(existing, eventId, currentTitle, false);
            if (refusal != null) {
                return refusal;
            }
            apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL, () -> {
                calendarClient.deleteEvent(config.calendarId(), eventId, NOTIFY_GUESTS);
                return null;
            });
            return framed("event " + eventId, "Event deleted and guests notified.", formatEvent(existing));
        } catch (Exception e) {
            Log.errorf(e, "Failed to delete Google Calendar event %s: %s", eventId, Problems.describe(e));
            return failureOrMissing(eventId, "delete calendar event", e);
        }
    }

    @Tool("Check calendar availability for a given date. Returns busy time ranges so you can find free slots.")
    public String checkAvailability(
            @P("Date to check in ISO-8601 format, e.g. 2026-05-10") String date) {

        LocalDate parsedDate = LocalDate.parse(date);

        ZoneId zone = timezoneNormalizer.userZone();
        String timeMin = parsedDate.atStartOfDay(zone).toInstant().toString();
        String timeMax = parsedDate.plusDays(1).atStartOfDay(zone).toInstant().toString();

        FreeBusyRequest request = new FreeBusyRequest(
                timeMin, timeMax,
                List.of(new FreeBusyRequest.FreeBusyItem(config.calendarId())));

        try {
            FreeBusyResponse response = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                    () -> calendarClient.queryFreeBusy(request));
            FreeBusyResponse.FreeBusyCalendar calendar = response.calendars().get(config.calendarId());
            if (calendar == null || calendar.unavailable()) {
                return "Busy times are unavailable for " + parsedDate + ".";
            }

            if (calendar.busy().isEmpty()) {
                return "No busy slots on " + parsedDate + ". Full day available.";
            }

            StringBuilder sb = new StringBuilder("Busy slots on " + parsedDate + ":\n");
            for (FreeBusyResponse.TimeRange range : calendar.busy()) {
                sb.append("- ").append(timezoneNormalizer.displayLocal(range.start()))
                        .append(" to ").append(timezoneNormalizer.displayLocal(range.end())).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            Log.errorf(e, "Failed to check calendar availability: %s", Problems.describe(e));
            return diagnoseFailure("check calendar availability", e);
        }
    }

    @Tool("Find available focus time slots of at least 2 hours on a given date. Uses freeBusy data and working hours to suggest gaps.")
    public String suggestFocusTime(
            @P("Date to check in ISO-8601 format, e.g. 2026-05-10") String date) {

        LocalDate parsedDate = LocalDate.parse(date);

        ZoneId zone = timezoneNormalizer.userZone();
        OffsetDateTime dayStart = parsedDate.atTime(config.workDayStart(), 0).atZone(zone).toOffsetDateTime();
        OffsetDateTime dayEnd = parsedDate.atTime(config.workDayEnd(), 0).atZone(zone).toOffsetDateTime();
        Duration minSlot = Duration.ofHours(config.focusTimeHours());

        FreeBusyRequest request = new FreeBusyRequest(
                dayStart.toInstant().toString(),
                dayEnd.toInstant().toString(),
                List.of(new FreeBusyRequest.FreeBusyItem(config.calendarId())));

        try {
            FreeBusyResponse response = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                    () -> calendarClient.queryFreeBusy(request));
            FreeBusyResponse.FreeBusyCalendar calendar = response.calendars().get(config.calendarId());
            if (calendar == null || calendar.unavailable()) {
                return "Busy times are unavailable for " + parsedDate + ".";
            }

            List<OffsetDateTime> boundaries = new ArrayList<>();
            boundaries.add(dayStart);

            for (FreeBusyResponse.TimeRange range : calendar.busy()) {
                boundaries.add(OffsetDateTime.parse(range.start()));
                boundaries.add(OffsetDateTime.parse(range.end()));
            }

            boundaries.add(dayEnd);
            boundaries.sort(OffsetDateTime::compareTo);

            List<String> focusSlots = new ArrayList<>();
            for (int i = 0; i < boundaries.size() - 1; i += 2) {
                OffsetDateTime slotStart = boundaries.get(i);
                OffsetDateTime slotEnd = boundaries.get(i + 1);
                Duration gap = Duration.between(slotStart, slotEnd);
                if (!gap.minus(minSlot).isNegative()) {
                    focusSlots.add(String.format("- %s to %s (%dh%dm free)",
                            timezoneNormalizer.displayLocal(slotStart),
                            timezoneNormalizer.displayLocal(slotEnd),
                            gap.toHours(),
                            gap.toMinutesPart()));
                }
            }

            if (focusSlots.isEmpty()) {
                return "No focus time slots of " + config.focusTimeHours() + "h+ available on " + parsedDate
                        + " within working hours (" + config.workDayStart() + ":00-" + config.workDayEnd() + ":00).";
            }

            return "Focus time slots on " + parsedDate + ":\n" + String.join("\n", focusSlots);
        } catch (Exception e) {
            Log.errorf(e, "Failed to suggest focus time: %s", Problems.describe(e));
            return diagnoseFailure("suggest focus time", e);
        }
    }

    private String refusalFor(String eventId, String currentTitle, boolean moves) throws Exception {
        CalendarEvent existing = apiExecutor.executeWithAuthRetry(GoogleCalendarScopes.ALL,
                () -> calendarClient.getEvent(config.calendarId(), eventId));
        return refusalFor(existing, eventId, currentTitle, moves);
    }

    private String refusalFor(CalendarEvent existing, String eventId, String currentTitle, boolean moves) {
        if ("cancelled".equals(existing.status())) {
            return noEvent(eventId);
        }
        String actual = existing.summary() != null ? existing.summary() : "";
        if (currentTitle == null || !actual.strip().equalsIgnoreCase(currentTitle.strip())) {
            return framed("event " + eventId, "Refused: currentTitle is not the title of event " + eventId
                    + ". Nothing was changed; call listEvents to get the right id.", "Title: " + actual);
        }
        if (moves && existing.start() != null && existing.start().dateTime() == null) {
            return "Event " + eventId + " is an all-day event; moving it to a time is not supported here.";
        }
        return null;
    }

    private String failureOrMissing(String eventId, String operation, Exception e) {
        if (e instanceof WebApplicationException web
                && (web.getResponse().getStatus() == 404 || web.getResponse().getStatus() == 410)) {
            return noEvent(eventId);
        }
        return diagnoseFailure(operation, e);
    }

    private String noEvent(String eventId) {
        return "No event with id " + eventId + " in calendar " + config.calendarId()
                + ", or it was already deleted. Call listEvents for the current ids.";
    }

    private String zoneOrDefault(String timeZone) {
        return timeZone == null || timeZone.isBlank() ? timezoneNormalizer.userZone().getId() : timeZone.strip();
    }

    private static boolean isKnownZone(String zone) {
        return ZoneId.getAvailableZoneIds().contains(zone);
    }

    private static String unknownZoneRefusal(String zone) {
        return "Unknown time zone: " + zone + ". Use an IANA name such as America/Sao_Paulo.";
    }

    private static boolean isPlainDate(String value) {
        return value != null && PLAIN_DATE.matcher(value).matches();
    }

    private static List<String> recurrenceLines(List<String> recurrence) {
        if (recurrence == null || recurrence.isEmpty()) {
            return null;
        }
        return recurrence.stream()
                .map(line -> line == null ? "" : line.strip())
                .toList();
    }

    private static String recurrenceRefusal(List<String> lines) {
        if (lines == null) {
            return null;
        }
        if (lines.size() > MAX_RECURRENCE_LINES) {
            return "Give at most " + MAX_RECURRENCE_LINES + " recurrence lines.";
        }
        for (String line : lines) {
            if (RECURRENCE_PREFIXES.stream().noneMatch(prefix -> startsWithIgnoringCase(line, prefix))) {
                return "Recurrence line '" + echoed(line) + "' must start with RRULE:, EXRULE:, RDATE: or EXDATE:.";
            }
            if (startsWithIgnoringCase(line, RRULE_PREFIX) && !hasFreq(line)) {
                return "Recurrence line '" + echoed(line) + "' needs FREQ, for example RRULE:FREQ=WEEKLY;BYDAY=MO.";
            }
        }
        return null;
    }

    private static boolean hasFreq(String rrule) {
        return Arrays.stream(rrule.substring(RRULE_PREFIX.length()).split(";"))
                .anyMatch(part -> startsWithIgnoringCase(part, "FREQ="));
    }

    /** RFC 5545 names are case-insensitive, so {@code rrule:freq=weekly} is as valid as its uppercase form. */
    private static boolean startsWithIgnoringCase(String text, String prefix) {
        return text.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    /**
     * Days from {@code start} to the first day the rule's plain BYDAY values allow, or 0 when the start
     * already matches or the rule cannot be judged here. Rules with BYMONTHDAY or BYSETPOS choose days
     * by position, and ordinal BYDAY values such as 1MO or -1FR are not plain weekdays, so those keep the
     * start as given.
     */
    private static int daysToFirstMatch(List<String> lines, LocalDate start) {
        String rule = lines == null ? null
                : lines.stream()
                        .filter(line -> startsWithIgnoringCase(line, RRULE_PREFIX))
                        .findFirst()
                        .orElse(null);
        if (rule == null) {
            return 0;
        }
        List<String> parts = Arrays.asList(rule.substring(RRULE_PREFIX.length()).split(";"));
        if (hasPart(parts, BYMONTHDAY_PREFIX) || hasPart(parts, BYSETPOS_PREFIX)) {
            return 0;
        }
        Set<DayOfWeek> plainDays = plainByDayValues(parts);
        if (plainDays.isEmpty() || plainDays.contains(start.getDayOfWeek())) {
            return 0;
        }
        for (int shift = 1; shift < 7; shift++) {
            if (plainDays.contains(start.plusDays(shift).getDayOfWeek())) {
                return shift;
            }
        }
        return 0;
    }

    private static boolean hasPart(List<String> parts, String prefix) {
        return parts.stream().anyMatch(part -> startsWithIgnoringCase(part, prefix));
    }

    private static Set<DayOfWeek> plainByDayValues(List<String> parts) {
        return parts.stream()
                .filter(part -> startsWithIgnoringCase(part, BYDAY_PREFIX))
                .flatMap(part -> Arrays.stream(part.substring(BYDAY_PREFIX.length()).split(",")))
                .map(token -> DAYS_BY_CODE.get(token.strip().toUpperCase(Locale.ROOT)))
                .filter(day -> day != null)
                .collect(Collectors.toSet());
    }

    private static String echoed(String line) {
        return line.length() > MAX_ECHOED_LINE ? line.substring(0, MAX_ECHOED_LINE) : line;
    }

    private static EventDateTime eventTime(String isoTime, String zone) {
        return eventTime(OffsetDateTime.parse(isoTime), zone);
    }

    private static EventDateTime eventTime(OffsetDateTime time, String zone) {
        return new EventDateTime(time.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), null, zone);
    }

    private static String weekdayDate(LocalDate day) {
        return day.format(WEEKDAY_DATE);
    }

    private LocalDate localDay(EventDateTime time) {
        return time.dateTime() == null ? LocalDate.parse(time.date()) : localTime(time).toLocalDate();
    }

    /** The instant in the configured zone; the date and the weekday printed for it both come from this value. */
    private ZonedDateTime localTime(EventDateTime time) {
        return OffsetDateTime.parse(time.dateTime()).atZoneSameInstant(timezoneNormalizer.userZone());
    }

    private String formatWhen(EventDateTime time) {
        return time.dateTime() == null
                ? weekdayDate(LocalDate.parse(time.date())) + " (all day)"
                : localTime(time).format(WEEKDAY_TIME);
    }

    private String diagnoseFailure(String operation, Exception e) {
        return GoogleApiDiagnostics.diagnose(operation, e);
    }

    private static String framed(String source, String preamble, String body) {
        return UntrustedFrame.render("calendar", source, preamble, body, UntrustedFrame.MAX_CHARS);
    }

    private String formatEvent(CalendarEvent event) {
        StringBuilder sb = new StringBuilder();
        sb.append(event.summary() != null ? event.summary() : "(no title)");

        if (event.start() != null) {
            sb.append(" | Start: ").append(formatWhen(event.start()));
        }
        if (event.end() != null) {
            sb.append(" | End: ").append(formatWhen(event.end()));
        }
        if (event.location() != null) {
            sb.append(" | Location: ").append(event.location());
        }
        if (!event.attendees().isEmpty()) {
            sb.append(" | Attendees: ");
            sb.append(event.attendees().stream()
                    .map(a -> a.displayName() != null ? a.displayName() : a.email())
                    .collect(Collectors.joining(", ")));
        }
        if (event.hangoutLink() != null) {
            sb.append(" | Meet: ").append(event.hangoutLink());
        }
        if (event.id() != null) {
            sb.append(" | ID: ").append(event.id());
        }
        if (event.recurringEventId() != null) {
            sb.append(" | Repeats (series ID: ").append(event.recurringEventId()).append(")");
        }
        if (event.htmlLink() != null) {
            sb.append(" | Link: ").append(event.htmlLink());
        }
        return sb.toString();
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return CalendarSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return CalendarSummaries.TABLE.describe(toolName, arguments, language);
    }
}
