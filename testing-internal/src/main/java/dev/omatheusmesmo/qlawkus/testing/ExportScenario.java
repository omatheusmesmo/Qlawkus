package dev.omatheusmesmo.qlawkus.testing;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.UserProfile;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillChanges;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import io.quarkus.arc.Arc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An agent with something in every store, and what its export holds whichever backend it runs on. */
public final class ExportScenario {

    public static final String MANIFEST = "manifest.json";
    public static final String SKILL = "export-example";

    private static final LocalDate DAY = LocalDate.of(2001, 2, 3);
    private static final String SOURCE = "export-example";
    private static final String LATER = "export-later";
    private static final String TASK = DynamicTaskScheduler.ID_PREFIX + "export-example";
    private static final String JOURNAL_COPY = "A copy of an example day that is kept to be searched";
    private static final String JOURNAL = "An example day.";
    private static final String OWNER = "Example Owner";
    private static final String TURN = "00000000-0000-4000-8000-0000000e0001";
    private static final Pattern SET_BY_THE_STORE = Pattern
            .compile("(?m)^createdAt: .*$|\"(createdAt|lastActiveAt|uses)\" : [^,\\n]*,?|\"installedFiles\" : \\{[^}]*},?");
    private static final Pattern VECTOR = Pattern.compile("(-?\\d+(\\.\\d+)?([eE]-?\\d+)?\\s*,\\s*){32}");

    private String ownerBefore;
    private String profileBefore;

    /**
     * @param secret a value this instance is configured with, which ends up in what the agent wrote
     */
    public void seed(String secret) {
        UserProfile owner = store(UserProfileStore.class).load();
        UserProfile changed = owner == null ? new UserProfile() : owner;
        ownerBefore = changed.name;
        profileBefore = changed.profile;
        changed.rename(OWNER);
        changed.rewriteProfile("Prefers short answers.");
        store(UserProfileStore.class).save(changed);
        store(FactStore.class).store("The example key is " + secret, Map.of("source", SOURCE, FactOrigin.KEY,
                FactOrigin.OWNER.value(), FactStore.STORED_AT, "2001-02-03T04:05:06Z"));
        store(FactStore.class).store(JOURNAL_COPY, Map.of("source", MemorySource.EPISODIC_CONSOLIDATOR.value()));
        store(EpisodicStore.class).storeEpisode(DAY, JOURNAL, 4);
        store(SkillStore.class).save(new Skill(SKILL, "An example skill", "1. Do the example"), SkillCreator.AGENT);
        store(ScheduledTaskStore.class).save(new ScheduledTask(TASK, ConversationId.SHARED,
                TaskDestination.CONVERSATION, "Water the example plant", "0 0 9 * * ?", false, Instant.now(),
                TaskStatus.ACTIVE));
        store(DynamicTaskScheduler.class).restore();
        store(FeedbackStore.class).save(new ReplyFeedback(TURN, ConversationId.SHARED, Rating.NOT_HELPFUL,
                "An example note with " + secret, List.of(), List.of(SKILL), Instant.now(), Instant.now()));
        store(WorkingMemoryStore.class).updateMessages(ConversationId.SHARED,
                List.of(UserMessage.from("An example question"), AiMessage.from("An example answer")));
    }

    public void clean() {
        UserProfile owner = store(UserProfileStore.class).load();
        owner.rename(ownerBefore);
        owner.rewriteProfile(profileBefore);
        store(UserProfileStore.class).save(owner);
        store(FactStore.class).purgeBySource(SOURCE);
        store(FactStore.class).listAll().stream()
                .filter(fact -> List.of(JOURNAL, JOURNAL_COPY, "Another day.").contains(fact.text()))
                .forEach(fact -> store(FactStore.class).delete(fact.id()));
        store(EpisodicStore.class).deleteForDate(DAY);
        store(SkillStore.class).delete(SKILL);
        store(SkillStore.class).delete(LATER);
        store(DynamicTaskScheduler.class).cancel(TASK);
        store(ScheduledTaskStore.class).delete(TASK);
        store(FeedbackStore.class).delete(TURN);
        store(WorkingMemoryStore.class).deleteMessages(ConversationId.SHARED);
    }

    /** The entries of the archive as text, in the order they were written. */
    public static Map<String, String> read(byte[] archive) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    /** A whole archive with these entries. */
    public static byte[] write(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(archive)) {
            Map<String, String> all = new LinkedHashMap<>(entries);
            all.putIfAbsent(MANIFEST, "{\"formatVersion\":1}");
            for (Map.Entry<String, String> entry : all.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return archive.toByteArray();
    }

    public static void assertHoldsTheState(Map<String, String> entries, String secret) {
        assertThat(entries.keySet(), hasItems("persona/soul.md", "owner/owner.md", "facts/facts.jsonl",
                "journals/" + DAY + ".md", "skills/" + SKILL + "/SKILL.md", "skills/skills.json",
                "tasks/" + TASK + ".json", "feedback/feedback.jsonl",
                "settings/permissions.json"));
        assertThat(entries.get("owner/owner.md"), allOf(containsString(OWNER), containsString("Prefers short answers.")));
        assertThat(entries.get("facts/facts.jsonl"), containsString("The example key is [redacted]"));
        assertThat("no hash of the text that had the secret", entries.get("facts/facts.jsonl"),
                not(containsString(FactChunker.factId("The example key is " + secret))));
        assertThat("a journal is not repeated as a fact", entries.get("facts/facts.jsonl"), not(containsString(JOURNAL_COPY)));
        assertThat(entries.get("journals/" + DAY + ".md"), containsString("An example day."));
        assertThat(entries.get("skills/" + SKILL + "/SKILL.md"), containsString("1. Do the example"));
        JsonNode skill = json(entries, "skills/skills.json").path(SKILL);
        assertThat(skill.path("state").asString(), is("ACTIVE"));
        assertThat(skill.path("creator").asString(), is("AGENT"));
        assertThat(json(entries, "tasks/" + TASK + ".json").path("task").asString(), is("Water the example plant"));

        JsonNode mark = json(entries, "feedback/feedback.jsonl");
        assertThat(mark.path("turnId").asString(), is(TURN));
        assertThat(mark.path("rating").asString(), is("not_helpful"));
        assertThat(mark.path("note").asString(), is("An example note with [redacted]"));

        assertThat(List.copyOf(entries.keySet()).getLast(), is(MANIFEST));
        JsonNode manifest = json(entries, MANIFEST);
        assertThat(texts(manifest.path("masked")), hasItem("facts/facts.jsonl"));
        entries.forEach((name, content) -> {
            assertThat("no secret in " + name, content, not(containsString(secret)));
            assertThat("no vector in " + name, VECTOR.matcher(content).find(), is(false));
        });
    }

    /**
     * An import gives back what was exported, but for the times a store sets itself, what only the first agent counted and
     * the digests of the installed files, which are those of the files as they were restored.
     */
    public static void assertSameState(Map<String, String> exported, Map<String, String> again) {
        assertThat(again.keySet(), is(exported.keySet()));
        exported.forEach((name, content) -> {
            if (!MANIFEST.equals(name)) {
                assertThat(name, SET_BY_THE_STORE.matcher(again.get(name)).replaceAll(""),
                        is(SET_BY_THE_STORE.matcher(content).replaceAll("")));
            }
        });
        assertThat("no restored file counts as changed", store(SkillStore.class).changesSinceInstall(SKILL)
                .map(SkillChanges::describe).orElse(""), is(""));
        assertThat("a search finds the imported day", store(FactStore.class).listAll().stream()
                .anyMatch(fact -> JOURNAL.equals(fact.text()) && FactOrigin.EXTERNAL.value().equals(fact.origin())), is(true));
        assertThat("the scheduler runs the imported task", store(DynamicTaskScheduler.class).list().stream()
                .anyMatch(view -> TASK.equals(view.task().id())), is(true));
    }

    /** What the owner did after the archive was written, which a replacement takes back. */
    public void goOn() {
        UserProfile owner = store(UserProfileStore.class).load();
        owner.rename("Another Name");
        store(UserProfileStore.class).save(owner);
        store(FactStore.class).store("Something learned later", Map.of("source", SOURCE));
        store(SkillStore.class).save(new Skill(LATER, "A later skill", "1. Do it later"), SkillCreator.AGENT);
        store(EpisodicStore.class).deleteForDate(DAY);
        store(EpisodicStore.class).storeEpisode(DAY, "Another day.", 1);
        store(WorkingMemoryStore.class).appendMessages(ConversationId.SHARED, List.of(UserMessage.from("A later question")),
                false);
    }

    /** How many items of every part the report counts under {@code field}. */
    public static int count(JsonNode report, String field) {
        return report.path("parts").valueStream().mapToInt(part -> part.path(field).asInt()).sum();
    }

    public static void assertHoldsNoConversation(Map<String, String> entries) {
        assertThat(entries.keySet(), not(hasItem(startsWith("conversations/"))));
        assertThat(String.join("", entries.values()), not(containsString("An example question")));
    }

    public static void assertHoldsTheConversation(Map<String, String> entries) {
        String directory = "conversations/" + ConversationId.SHARED;
        assertThat(json(entries, directory + "/session.json").path("kind").asString(), is("MAIN"));
        assertThat(entries.get(directory + "/messages.jsonl"),
                allOf(containsString("An example question"), containsString("An example answer")));
    }

    public static JsonNode json(Map<String, String> entries, String name) {
        return JsonMapper.shared().readTree(entries.get(name));
    }

    public static List<String> texts(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).toList();
    }

    private static <T> T store(Class<T> type) {
        return Arc.container().instance(type).get();
    }
}
