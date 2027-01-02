package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.AccessSource;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class SpecialistFilesTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final String BODY = "Read the diff and name each risk.";
    private static final ToolAccessRegistry TOOLS = new ToolAccessRegistry(List.of(
            new ToolAccessEntry("readFile", AccessClass.READ, AccessSource.INFERRED, "FileTool"),
            new ToolAccessEntry("writeFile", AccessClass.UPDATE, AccessSource.INFERRED, "FileTool")));

    @TempDir
    Path directory;

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @ParameterizedTest
    @ValueSource(strings = { "Finds risks", "Says \"no\": often, # not a comment", "---", "true", "é, ç and 漢字",
            "A long line that a writer of YAML may want to break in two, because it is longer than eighty characters" })
    void aSpecialistMovesBetweenTwoInstancesAsOneFile(String description) {
        var original = new SpecialistDefinition("risk-review", "Read the diff.\n\n---\n# Risks\n- `code`: \"x\"",
                SpecialistsConfig.Tier.FALLBACK, true, description, null);
        catalog("first").create(original);

        String file = files("first").write("risk-review");
        var imported = files("second").read(file);

        assertEquals("---", file.lines().toList().get(4), "each key is on one line, for readers that know little YAML");
        assertEquals(List.of(), imported.ignored());
        assertEquals(new SpecialistDefinition(original.id(), original.instructions(), original.model(), false, description,
                null), catalog("second").get("risk-review"));
        assertEquals(file, files("second").write("risk-review"));
    }

    @Test
    void aSpecialistWithoutADescriptionMovesToo() {
        catalog("first").create(new SpecialistDefinition("risk-review", BODY, SpecialistsConfig.Tier.DEFAULT, true));

        files("second").read(files("first").write("risk-review"));

        assertEquals(new SpecialistDefinition("risk-review", BODY, SpecialistsConfig.Tier.DEFAULT, false),
                catalog("second").get("risk-review"));
    }

    @Test
    void aFileOfAnotherAgentIsReadAndWhatMeansNothingHereIsNamed() {
        var imported = files("home").read("---\r\nname: risk-review\r\ndescription: Finds risks\r\nmodel: large\r\n"
                + "tools: readFile, readFile\r\ncolor: blue\r\narea: [1]\r\n---\r\n\r\n" + BODY + "\r\n");

        assertEquals(List.of("color", "area", "tools", "model"), imported.ignored());
        assertEquals(new SpecialistView("risk-review", "Finds risks", BODY, SpecialistsConfig.Tier.DEFAULT, false,
                SpecialistView.Origin.OWNER, false, null, null, false, List.of()), imported.specialist());
    }

    @ParameterizedTest
    @ValueSource(strings = { "[writeFile]", "[readFile, writeFile]", "readFile, secret-text", "'*'" })
    void aFileThatAsksForMoreThanReadingIsRefused(String tools) {
        refused(400, "tool", role("risk-review", "tools: " + tools, BODY));
    }

    @ParameterizedTest
    @ValueSource(strings = { "../secret-text", "Secret-Text", "/etc/secret-text", "\"\"",
            "secret-text-that-is-longer-than-32-characters" })
    void aHostileNameIsRefused(String name) {
        refused(400, "name must be", role(name, "model: default", BODY));
    }

    @Test
    void aFileThatCannotBeUsedIsRefusedAndNotRepeated() {
        refused(400, "frontmatter", "secret-text");
        refused(400, "frontmatter", "");
        refused(400, "not valid YAML", role("risk-review", "description: \"secret-text", BODY));
        refused(400, "tools must be a list", role("risk-review", "tools: {secret-text: 1}", BODY));
        refused(400, "credentials", role("risk-review", "model: default", "secret-text -----BEGIN PRIVATE KEY-----"));
        refused(400, "instructions must hold", role("risk-review", "model: default",
                "x".repeat(SpecialistDefinition.MAX_INSTRUCTIONS + 1)));
        refused(413, "at most", role("risk-review", "model: default", "x".repeat(SpecialistFiles.MAX_CHARACTERS)));
    }

    @Test
    void anImportNeverReplacesASpecialist() {
        catalog("home").create(new SpecialistDefinition("risk-review", "Mine.", SpecialistsConfig.Tier.DEFAULT, true));

        refused(409, "already exists", role("risk-review", "model: default", BODY));

        assertEquals("Mine.", catalog("home").get("risk-review").instructions());
    }

    private void refused(int status, String reason, String file) {
        var before = catalog("home").list();
        var problem = assertThrows(SpecialistProblem.class, () -> files("home").read(file));
        assertEquals(status, problem.status());
        assertTrue(problem.getMessage().contains(reason), problem.getMessage());
        assertFalse(problem.getMessage().contains("secret-text"), problem.getMessage());
        assertEquals(before, catalog("home").list());
    }

    private static String role(String name, String frontmatter, String body) {
        return "---\nname: " + name + "\n" + frontmatter + "\n---\n" + body + "\n";
    }

    private SpecialistFiles files(String instance) {
        return new SpecialistFiles(catalog(instance), TOOLS);
    }

    private SpecialistCatalog catalog(String instance) {
        return new SpecialistCatalog(directory.resolve(instance).resolve("specialists.json"), JsonMapper.builder().build(),
                TestSettings.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK), new SecretRedactor(null) {
                    @Override
                    public String redact(String text) {
                        return text;
                    }
                }, VALIDATORS.getValidator(), new ShippedSpecialists(List.of()));
    }
}
