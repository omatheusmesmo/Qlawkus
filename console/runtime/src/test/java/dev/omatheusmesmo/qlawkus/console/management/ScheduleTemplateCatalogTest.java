package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScheduleTemplateCatalogTest {
    @TempDir
    Path temp;

    @Test
    void combinesBundledAndCustomTemplatesAndSkipsInvalidEntries() throws Exception {
        Path file = temp.resolve("extra.json");
        Files.writeString(file, """
                [{"id":"bad","time":"25:00","days":["MON"]},
                 {"id":"extra","title":"Extra","description":"Custom template","prompt":"Review today's notes",
                  "time":"12:30","days":["MON","FRI"],"requires":[]}]
                """);
        var templates = ScheduleTemplateCatalog.load(Optional.of(file));
        var ids = templates.stream().map(ScheduleTemplateCatalog.Entry::id).toList();
        assertTrue(ids.containsAll(List.of("morning-summary", "weekly-review", "extra")));
        assertFalse(ids.contains("bad"));
    }

    @Test
    void convertsOneDayAndEveryDayToQuartz() {
        assertEquals("0 35 17 ? * FRI *", TemplateSchedule.parse("17:35", List.of("FRI")).cron());
        assertEquals("0 0 8 ? * * *", TemplateSchedule.parse("08:00",
                List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")).cron());
        assertThrows(IllegalArgumentException.class, () -> TemplateSchedule.parse("25:00", List.of("MON")));
        assertThrows(IllegalArgumentException.class, () -> TemplateSchedule.parse("08:00", List.of()));
    }
}
