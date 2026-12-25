package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tool.reread.ScriptedReads;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.quarkiverse.langchain4j.compaction.TokenCounter;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * The reread row of the long-task table (#1030, #1034): the 45 round script of {@link LongTurnFixture} reads and edits
 * real files through the real tool chain and the owner compaction profile, once with every read forced (the text each
 * time, as before the guard) and once as the model would ask. A read whose pointer lost its text to the compaction of
 * the very next request is asked again, the way the note tells the model to, and counted.
 */
@QuarkusTest
@TestProfile(LongTurnCompactionFixtureTest.Profiles.class)
class RereadGuardScenarioTest {

    @Inject
    QlawToolProvider tools;

    @Inject
    ChatMemoryProvider memories;

    @Inject
    WorkspaceConfinement workspace;

    @Inject
    TokenCounter counter;

    @Inject
    LongTurnCompactionFixtureTest.Compactions compactions;

    record Row(int full, int pointers, int askedAgain, int compactions, long promptTokens) {

        String text(String label) {
            return "long-task reread-guard=%s full=%d pointer=%d asked-again=%d compactions=%d prompt-tokens=%d"
                    .formatted(label, full, pointers, askedAgain, compactions, promptTokens);
        }
    }

    @Test
    void theGuardServesFewerTextsWithoutEverHidingTheCurrentOne() throws IOException {
        Row off = play(true);
        Row on = play(false);

        System.out.println(off.text("off"));
        System.out.println(on.text("on"));
        assertEquals(0, off.pointers());
        assertTrue(on.pointers() > 0, on.text("on"));
        assertTrue(on.full() < off.full(), on.text("on"));
        assertTrue(on.promptTokens() < off.promptTokens(), on.text("on"));
        assertTrue(on.compactions() <= off.compactions(), on.text("on"));
    }

    private Row play(boolean force) throws IOException {
        String conversation = "reread-scenario-" + UUID.randomUUID();
        Path directory = workspace.getWorkspacePath().resolve("target").resolve(conversation);
        Files.createDirectories(directory);
        try {
            ScriptedReads reads = new ScriptedReads(tools, memories, conversation);
            int full = 0;
            int pointers = 0;
            int askedAgain = 0;
            long prompt = 0;
            Set<String> written = new HashSet<>();
            for (LongTurnFixture.Round round : LongTurnFixture.script(LongTurnFixture.FEW_FILES)) {
                Path file = directory.resolve(round.path() + ".java");
                if (!round.path().isEmpty() && written.add(round.contentTag())) {
                    Files.writeString(file, content(round));
                }
                if (!round.isRead()) {
                    reads.otherTool(LongTurnFixture.output(round));
                } else {
                    String arguments = "{\"path\":\"" + workspace.getWorkspacePath().relativize(file) + "\",\"force\":"
                            + force + "}";
                    boolean pointer = reads.call(arguments).contains(ScriptedReads.POINTER);
                    pointers += pointer ? 1 : 0;
                    full += pointer ? 0 : 1;
                    if (!reads.context().contains(round.contentTag())) {
                        assertTrue(pointer, "a full read left the context at once");
                        prompt += counter.count(reads.memory().messages());
                        assertFalse(reads.call(arguments).contains(ScriptedReads.POINTER));
                        askedAgain++;
                        full++;
                    }
                    assertTrue(reads.context().contains(round.contentTag()), "round " + round.number());
                }
                prompt += counter.count(reads.memory().messages());
            }
            return new Row(full, pointers, askedAgain, compactions.of(conversation), prompt);
        } finally {
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(directory);
        }
    }

    private static String content(LongTurnFixture.Round round) {
        StringBuilder text = new StringBuilder(round.contentTag()).append('\n');
        for (int row = 0; text.length() < LongTurnFixture.OUTPUT_CHARS; row++) {
            text.append("row %03d of %s: nothing relevant here\n".formatted(row, round.path()));
        }
        return text.toString();
    }
}
