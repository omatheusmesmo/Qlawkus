package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CrewTemplateStoreTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-01T10:05:00Z");

    @TempDir
    Path state;

    @Test
    void roundTripsDraftAndConfirmedTemplatesUsingTreeModelWithoutCreatingMissingFiles() throws IOException {
        Path file = state.resolve("crew-templates.json");
        CrewTemplateStore store = new CrewTemplateStore(file, JsonMapper.builder().build());

        assertEquals(List.of(), store.list());
        assertTrue(Files.notExists(file));

        CrewTemplate draft = new CrewTemplate(
                "release-check",
                "Release Check",
                List.of(
                        new CrewTemplateTask("fetch", "Gather notes for the repo.", CrewAccess.READ,
                                List.of("readFile", "globFiles"), SpecialistsConfig.Tier.FALLBACK, List.of(), false),
                        new CrewTemplateTask("verify", "Verify the gathered notes.", CrewAccess.WRITE,
                                List.of("writeFile"), SpecialistsConfig.Tier.DEFAULT, List.of("fetch"), true)),
                List.of("repo", "date"),
                false,
                T0,
                T0,
                null);
        CrewTemplate confirmed = new CrewTemplate(
                "quick-audit",
                "Quick Audit",
                List.of(new CrewTemplateTask("audit", "Audit recent logs.", CrewAccess.READ, List.of(),
                        SpecialistsConfig.Tier.DEFAULT, List.of(), false)),
                List.of(),
                true,
                true,
                T0,
                T1,
                T1);

        store.saveAll(List.of(draft, confirmed));
        assertTrue(Files.isRegularFile(file));

        CrewTemplateStore reloaded = new CrewTemplateStore(file, JsonMapper.builder().build());
        CrewTemplate loadedDraft = reloaded.find("release-check").orElseThrow();
        assertFalse(loadedDraft.confirmed());
        assertFalse(loadedDraft.unattended());
        assertNull(loadedDraft.confirmedAt());
        assertEquals("Release Check", loadedDraft.title());
        assertEquals(List.of("repo", "date"), loadedDraft.placeholders());
        assertEquals(2, loadedDraft.tasks().size());
        assertEquals(CrewAccess.READ, loadedDraft.tasks().get(0).access());
        assertEquals(List.of("readFile", "globFiles"), loadedDraft.tasks().get(0).tools());
        assertEquals(SpecialistsConfig.Tier.FALLBACK, loadedDraft.tasks().get(0).model());
        assertEquals(List.of("fetch"), loadedDraft.tasks().get(1).after());
        assertTrue(loadedDraft.tasks().get(1).requiresSuccess());

        CrewTemplate loadedConfirmed = reloaded.find("quick-audit").orElseThrow();
        assertTrue(loadedConfirmed.confirmed());
        assertTrue(loadedConfirmed.unattended());
        assertEquals(T1, loadedConfirmed.confirmedAt());
        assertEquals(List.of(), loadedConfirmed.placeholders());

        JsonNode tree = JsonMapper.builder().build().readTree(Files.readAllBytes(file));
        assertTrue(tree.isArray());
        assertEquals(2, tree.size());
    }

    @Test
    void loadsLegacyEmptyFilesCleanly() throws IOException {
        Path file = state.resolve("crew-templates.json");
        CrewTemplateStore store = new CrewTemplateStore(file, JsonMapper.builder().build());

        for (String content : List.of("", "   \n", "[]", "{}", "{\"templates\":[]}")) {
            Files.writeString(file, content);
            assertEquals(List.of(), store.list());
        }
    }

    @Test
    void protectsBrokenCatalogAndRefusesOverwrite() throws IOException {
        Path file = state.resolve("crew-templates.json");
        Files.writeString(file, "{not valid json");
        CrewTemplateStore store = new CrewTemplateStore(file, JsonMapper.builder().build());

        assertEquals(503, assertThrows(SpecialistProblem.class, store::list).status());
        assertEquals("{not valid json", Files.readString(file));
    }

    @Test
    void legacyJsonWithoutUnattendedDefaultsToFalse() throws IOException {
        Path file = state.resolve("crew-templates.json");
        Files.writeString(file, """
                [
                  {
                    "id": "legacy-check",
                    "title": "Legacy Check",
                    "placeholders": [],
                    "confirmed": true,
                    "createdAt": "2026-12-01T10:00:00Z",
                    "updatedAt": "2026-12-01T10:00:00Z",
                    "confirmedAt": "2026-12-01T10:00:00Z",
                    "tasks": [
                      {
                        "name": "audit",
                        "brief": "Audit logs.",
                        "access": "READ",
                        "tools": ["readFile"],
                        "model": "DEFAULT",
                        "after": [],
                        "requiresSuccess": false
                      }
                    ]
                  }
                ]
                """);
        CrewTemplateStore store = new CrewTemplateStore(file, JsonMapper.builder().build());

        CrewTemplate loaded = store.find("legacy-check").orElseThrow();
        assertTrue(loaded.confirmed());
        assertFalse(loaded.unattended());
    }
}
