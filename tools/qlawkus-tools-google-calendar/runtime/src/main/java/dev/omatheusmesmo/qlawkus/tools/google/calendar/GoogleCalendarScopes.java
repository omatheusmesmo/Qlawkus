package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import java.util.List;

/** OAuth2 scopes required by the Google Calendar tool module. */
public final class GoogleCalendarScopes {

    public static final String CALENDAR = "https://www.googleapis.com/auth/calendar";
    public static final List<String> ALL = List.of(CALENDAR);

    private GoogleCalendarScopes() {
    }
}
