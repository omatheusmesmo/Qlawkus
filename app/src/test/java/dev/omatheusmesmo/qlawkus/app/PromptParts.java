package dev.omatheusmesmo.qlawkus.app;

import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Which part of the agent each character of a chat request comes from. A section of the system prompt or a message
 * nobody named here is an error, so a new part of the prompt cannot join the bill unseen.
 */
final class PromptParts {

    enum Part {
        INSTRUCTIONS("instructions and persona"),
        OWNER("owner profile"),
        SKILLS("skill index"),
        TOOLS("tool definitions"),
        STATE("state, notes and clock"),
        MEMORY("recalled memory"),
        HISTORY("earlier messages"),
        MESSAGE("this message"),
        TOOL_ROUNDS("tool calls and results");

        final String label;

        Part(String label) {
            this.label = label;
        }
    }

    private static final Map<String, Part> SECTIONS = Map.ofEntries(
            Map.entry("Acting", Part.INSTRUCTIONS),
            Map.entry("Workspace", Part.INSTRUCTIONS),
            Map.entry("Voice Replies", Part.INSTRUCTIONS),
            Map.entry("Reply language", Part.INSTRUCTIONS),
            Map.entry("Required language for this reply", Part.INSTRUCTIONS),
            Map.entry("Spoken conversation", Part.INSTRUCTIONS),
            Map.entry("Your Owner", Part.OWNER),
            Map.entry("Skills", Part.SKILLS),
            Map.entry("Current State", Part.STATE),
            Map.entry("Current Mood", Part.STATE),
            Map.entry("Earlier in this conversation", Part.STATE),
            Map.entry("Current Date & Time", Part.STATE));

    private static final Pattern HEADING = Pattern.compile("(?m)^## (.+)$");
    private static final String FIRST_SECTION = "Acting";
    private static final String LEDGER = "<task-ledger>";

    private PromptParts() {
    }

    static Map<Part, Integer> charsOf(JsonNode request) {
        Map<Part, Integer> chars = new EnumMap<>(Part.class);
        request.path("tools").forEach(tool -> add(chars, Part.TOOLS, tool.toString().length()));
        List<JsonNode> messages = request.path("messages").valueStream().toList();
        int last = lastOwnerMessage(messages);
        for (int i = 0; i < messages.size(); i++) {
            JsonNode message = messages.get(i);
            String text = text(message);
            switch (message.path("role").asString()) {
                case "system" -> system(chars, text);
                case "user" -> {
                    int own = withoutRecall(text).length();
                    add(chars, i == last ? Part.MESSAGE : Part.HISTORY, own);
                    add(chars, Part.MEMORY, text.length() - own);
                }
                case "assistant", "tool" -> add(chars, i > last ? Part.TOOL_ROUNDS : Part.HISTORY,
                        text.length() + message.path("tool_calls").toString().length());
                default -> throw new IllegalStateException("no part named for a message with the role "
                        + message.path("role").asString());
            }
        }
        return chars;
    }

    private static String withoutRecall(String text) {
        if (text.isBlank()) {
            return text;
        }
        return ((UserMessage) RecalledMemory.withoutRecall(List.of(UserMessage.from(text))).getFirst()).singleText();
    }

    private static void system(Map<Part, Integer> chars, String prompt) {
        int ledger = prompt.indexOf(LEDGER);
        if (ledger >= 0) {
            add(chars, Part.TOOL_ROUNDS, prompt.length() - ledger);
        }
        String sections = ledger < 0 ? prompt : prompt.substring(0, ledger);
        Part part = Part.INSTRUCTIONS;
        boolean persona = true;
        int start = 0;
        Matcher heading = HEADING.matcher(sections);
        while (heading.find()) {
            String name = heading.group(1).strip();
            persona = persona && !FIRST_SECTION.equals(name);
            if (persona) {
                continue;
            }
            add(chars, part, heading.start() - start);
            start = heading.start();
            part = SECTIONS.get(name);
            if (part == null) {
                throw new IllegalStateException("no part named for the section \"" + name + "\" of the system prompt");
            }
        }
        add(chars, part, sections.length() - start);
    }

    private static int lastOwnerMessage(List<JsonNode> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).path("role").asString())) {
                return i;
            }
        }
        return -1;
    }

    private static String text(JsonNode message) {
        JsonNode content = message.path("content");
        if (content.isArray()) {
            StringBuilder text = new StringBuilder();
            content.forEach(piece -> text.append(piece.path("text").asString("")));
            return text.toString();
        }
        return content.asString("");
    }

    private static void add(Map<Part, Integer> chars, Part part, int count) {
        if (count > 0) {
            chars.merge(part, count, Integer::sum);
        }
    }
}
