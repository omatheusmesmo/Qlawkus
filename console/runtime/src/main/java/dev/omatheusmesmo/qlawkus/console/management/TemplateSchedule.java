package dev.omatheusmesmo.qlawkus.console.management;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;

record TemplateSchedule(LocalTime time, List<DayOfWeek> days) {
    static TemplateSchedule parse(String time, List<String> days) {
        if (time == null || !time.matches("[0-9]{2}:[0-9]{2}")) {
            throw new IllegalArgumentException("Choose a time in HH:mm format.");
        }
        LocalTime parsed;
        try {
            parsed = LocalTime.parse(time);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Choose a valid time.", e);
        }
        if (days == null || days.isEmpty()) {
            throw new IllegalArgumentException("Choose at least one day.");
        }
        var selected = days.stream().map(TemplateSchedule::parseDay).distinct().sorted().toList();
        return new TemplateSchedule(parsed, selected);
    }

    private static DayOfWeek parseDay(String day) {
        for (DayOfWeek candidate : DayOfWeek.values()) {
            if (candidate.name().substring(0, 3).equals(day)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Choose valid weekdays.");
    }

    String cron() {
        String weekdays = days.size() == 7 ? "*"
                : String.join(",",
                        days.stream().map(day -> day.name().substring(0, 3)).toList());
        return "0 %d %d ? * %s *".formatted(time.getMinute(), time.getHour(), weekdays);
    }
}
