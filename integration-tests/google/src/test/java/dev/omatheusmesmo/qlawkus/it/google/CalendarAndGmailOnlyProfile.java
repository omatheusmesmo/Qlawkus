package dev.omatheusmesmo.qlawkus.it.google;

import java.util.Map;

import io.quarkus.test.junit.QuarkusTestProfile;

public class CalendarAndGmailOnlyProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
                "qlawkus.google.calendar.enabled", "true",
                "qlawkus.google.gmail.enabled", "true",
                "qlawkus.google.drive.enabled", "false",
                "qlawkus.google.sheets.enabled", "false",
                "qlawkus.google.storage.enabled", "false");
    }
}
