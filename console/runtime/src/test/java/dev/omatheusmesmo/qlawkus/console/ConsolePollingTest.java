package dev.omatheusmesmo.qlawkus.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class ConsolePollingTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates/console");
    private static final Pattern POLL = Pattern.compile("\\bevery \\d+m?s\\b[^\"]*");

    @Test
    void everyPollWaitsWhileTheTabIsHidden() throws IOException {
        List<String> polls = new ArrayList<>();
        try (Stream<Path> templates = Files.walk(TEMPLATES)) {
            for (Path template : templates.filter(file -> file.toString().endsWith(".html")).toList()) {
                Matcher poll = POLL.matcher(Files.readString(template));
                while (poll.find()) {
                    polls.add(template.getFileName() + ": " + poll.group());
                }
            }
        }

        assertFalse(polls.isEmpty(), "no poll found under " + TEMPLATES.toAbsolutePath());
        assertEquals(List.of(),
                polls.stream().filter(poll -> !poll.contains("[document.visibilityState=='visible'")).toList(),
                "these keep calling the agent from a tab nobody is looking at");
    }
}
