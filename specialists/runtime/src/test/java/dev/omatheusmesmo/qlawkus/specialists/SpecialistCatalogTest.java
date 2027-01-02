package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

class SpecialistCatalogTest {

    private static final ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final ShippedScore SCORE = new ShippedScore("maker/model", "2027-01-02", 14, 15);
    private static final TestSettings TIERS = TestSettings.of(SpecialistsConfig.Tier.DEFAULT,
            SpecialistsConfig.Tier.FALLBACK);

    @AfterAll
    static void closeValidator() {
        VALIDATORS.close();
    }

    @TempDir
    Path directory;

    @Test
    void persistsOwnerCreatedDefinitionsAndPreservesADisabledProfile() {
        var definition = new SpecialistDefinition("release-review", "Read the notes.", SpecialistsConfig.Tier.FALLBACK, true);
        var catalog = catalog();
        catalog.create(definition);
        assertEquals(List.of(definition), catalog().list());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> catalog.create(definition)).status());

        var disabled = new SpecialistDefinition(definition.id(), "Read the updated notes.", definition.model(), false);
        catalog.update(disabled);
        assertFalse(catalog().list().getFirst().enabled());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> catalog().resolve(List.of(definition.id()))).status());

        catalog().delete(definition.id());
        assertEquals(List.of(), catalog().list());
    }

    @Test
    void enforcesTheOwnersModelPolicyAndProtectsAnUnreadableCatalog() throws Exception {
        var invalid = new SpecialistDefinition("remote", "Review the text.", SpecialistsConfig.Tier.PRIMARY, true);
        var catalog = catalog();
        assertEquals(400, assertThrows(SpecialistProblem.class, () -> catalog.create(invalid)).status());
        var valid = new SpecialistDefinition("local", "Review the text.", SpecialistsConfig.Tier.FALLBACK, true);
        Path file = directory.resolve("specialists.json");
        Files.writeString(file, "broken json");

        assertEquals(503, assertThrows(SpecialistProblem.class, () -> catalog.create(valid)).status());
        assertEquals("broken json", Files.readString(file));
    }

    @Test
    void aCallTheOwnerApprovedCreatesTheSpecialistWithoutTheLoginOfTheTurn() {
        var delivery = new AgentDeliveryContext();
        var tools = new SpecialistTools(catalog(), null, delivery, CrewFixtures.admin(), null);
        try (var chat = delivery.scoped("console-chat", "rest", null, false)) {
            assertTrue(tools.createSpecialist("local", "Review the text.", "fallback").startsWith("An authenticated owner"));
            assertEquals("Created specialist local using FALLBACK.",
                    ApprovedExecution.run(() -> tools.createSpecialist("local", "Review the text.", "fallback")));
        }
    }

    @Test
    void aShippedRoleIsListedAndRunnableWithoutWritingTheCatalog() {
        var catalog = catalog(shipped("Find risks."));

        assertEquals(List.of(new SpecialistView("risk-review", "Finds risks", "Find risks.",
                SpecialistsConfig.Tier.DEFAULT, true, SpecialistView.Origin.SHIPPED, false, "Engineering", SCORE, false,
                List.of())), catalog.views());
        assertEquals("Find risks.", catalog.resolve(List.of("risk-review")).getFirst().instructions());
        assertFalse(Files.exists(directory.resolve("specialists.json")));
    }

    @Test
    void disablingAShippedRoleKeepsFollowingItsInstructions() {
        catalog(shipped("Find risks.")).update(role("Find risks.", false));

        var upgraded = catalog(shipped("Find risks and rank them."));
        var entry = upgraded.views().getFirst();

        assertEquals("Find risks and rank them.", entry.instructions());
        assertFalse(entry.enabled());
        assertEquals(SpecialistView.Origin.OVERRIDDEN, entry.origin());
        assertFalse(entry.shippedChanged());
    }

    @Test
    void anEditedRoleKeepsItsTextAndSaysWhenTheShippedOneChanged() {
        var edited = catalog(shipped("Find risks.")).update(role("Find risks in SQL.", true));
        assertFalse(edited.shippedChanged());
        assertEquals("Finds risks", edited.description());

        var upgraded = catalog(shipped("Find risks and rank them."));
        assertEquals("Find risks in SQL.", upgraded.get("risk-review").instructions());
        assertTrue(upgraded.views().getFirst().shippedChanged());

        assertFalse(upgraded.update(role("Find risks in SQL.", true)).shippedChanged());
    }

    @Test
    void savingARoleAsShippedOrRemovingTheOverrideBringsTheShippedOneBack() throws Exception {
        var catalog = catalog(shipped("Find risks."));
        catalog.update(role("Find risks in SQL.", true));
        assertEquals(SpecialistView.Origin.SHIPPED, catalog.update(role("Find risks.", true)).origin());
        assertEquals("[]", Files.readString(directory.resolve("specialists.json")));

        catalog.update(role("Find risks in SQL.", true));
        catalog.delete("risk-review");
        assertEquals("Find risks.", catalog.get("risk-review").instructions());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> catalog.delete("risk-review")).status());
        assertEquals(409, assertThrows(SpecialistProblem.class,
                () -> catalog.create(role("Find risks in SQL.", true))).status());
    }

    @Test
    void aSpecialistOfTheOwnerWinsOverARoleShippedLaterUnderTheSameName() throws Exception {
        catalog().create(new SpecialistDefinition("risk-review", "My own review.", SpecialistsConfig.Tier.FALLBACK,
                true));
        String stored = Files.readString(directory.resolve("specialists.json"));

        var upgraded = catalog(shipped("Find risks."));
        var entry = upgraded.views().getFirst();

        assertEquals("My own review.", entry.instructions());
        assertEquals(SpecialistsConfig.Tier.FALLBACK, entry.model());
        assertEquals(SpecialistView.Origin.OVERRIDDEN, entry.origin());
        assertFalse(entry.shippedChanged());
        assertEquals(stored, Files.readString(directory.resolve("specialists.json")));
        upgraded.delete("risk-review");
        assertEquals("Find risks.", upgraded.get("risk-review").instructions());
    }

    @Test
    void changesToShippedRolesLeaveTheRoomOfTheOwnersOwnSpecialists() {
        var catalog = catalog(shipped("Find risks."));
        catalog.update(role("Find risks.", false));
        for (int i = 0; i < 24; i++) {
            catalog.create(new SpecialistDefinition("own-" + i, "Review.", SpecialistsConfig.Tier.FALLBACK, true));
        }

        assertEquals(409, assertThrows(SpecialistProblem.class, () -> catalog.create(new SpecialistDefinition(
                "one-more", "Review.", SpecialistsConfig.Tier.FALLBACK, true))).status());
        assertEquals(25, catalog().list().size(), "a build that no longer ships the role must still read the catalog");
    }

    @Test
    void turnedOffShippedRolesDisappearAndTheOwnersChangesStay() {
        catalog(shipped("Find risks.")).update(role("Find risks in SQL.", true));
        var ships = new ShippedSpecialists(
                List.of(new ShippedSpecialist("risk-review", "Finds risks", "Find risks.", null, null, true, List.of()),
                        new ShippedSpecialist("docs-review", "Checks a page", "Read the page.", null, null, true,
                                List.of())));

        var catalog = catalog(TIERS.withShipped(false), ships);

        assertEquals(List.of("risk-review"), catalog.list().stream().map(SpecialistDefinition::id).toList());
        assertEquals(SpecialistView.Origin.OWNER, catalog.views().getFirst().origin());
        assertEquals("Find risks in SQL.", catalog.get("risk-review").instructions());
    }

    @Test
    void readsACatalogWrittenBeforeDescriptionsAndKeepsItsShape() throws Exception {
        Path file = directory.resolve("specialists.json");
        String earlier = "[{\"id\":\"own\",\"instructions\":\"Review.\",\"model\":\"FALLBACK\",\"enabled\":true}]";
        Files.writeString(file, earlier);
        var catalog = catalog();

        catalog.update(catalog.get("own"));

        var json = JsonMapper.builder().build();
        assertEquals(json.readTree(earlier), json.readTree(Files.readString(file)));
    }

    @Test
    void refusesToWriteACatalogTheNextReadWouldReject() throws Exception {
        var ships = IntStream.range(0, 400)
                .mapToObj(i -> new ShippedSpecialist("role-" + i, "A role", "Review.", null, null, true, List.of()))
                .toList();
        var catalog = catalog(TIERS, new ShippedSpecialists(ships));
        String text = "x".repeat(SpecialistDefinition.MAX_INSTRUCTIONS);
        String refusal = null;
        for (int i = 0; i < 400 && refusal == null; i++) {
            try {
                catalog.update(new SpecialistDefinition("role-" + i, text, SpecialistsConfig.Tier.FALLBACK, true));
            } catch (SpecialistProblem full) {
                refusal = full.getMessage();
            }
        }

        assertTrue(refusal != null && refusal.contains("full"), refusal);
        assertEquals(400, catalog.list().size());
    }

    @Test
    void theScoreIsShownOnlyForTheInstructionsItMeasured() {
        var catalog = catalog(shipped("Find risks."));

        assertEquals(SCORE, catalog.update(role("Find risks.", false)).score());

        var edited = catalog.update(role("Find risks in SQL.", true));
        assertNull(edited.score());
        assertEquals("Engineering", edited.area());
        assertEquals(edited, catalog.views().getFirst());
    }

    @Test
    void aRoleShippedOffStartsDisabledAndTurnsBackOffWhenRestored() throws Exception {
        var catalog = catalog(shippedOff("Find risks."));
        var initial = catalog.views().getFirst();
        assertFalse(initial.enabled());
        assertTrue(initial.defaultOff());
        assertEquals(SpecialistView.Origin.SHIPPED, initial.origin());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> catalog.resolve(List.of("risk-review"))).status());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> catalog.resolveEnabled("risk-review")).status());

        var enabled = catalog.update(role("Find risks.", true));
        assertTrue(enabled.enabled());
        assertTrue(enabled.defaultOff());
        assertEquals(SpecialistView.Origin.OVERRIDDEN, enabled.origin());
        assertEquals("Find risks.", catalog.resolve(List.of("risk-review")).getFirst().instructions());

        var upgraded = catalog(shippedOff("Find risks and rank them."));
        assertTrue(upgraded.get("risk-review").enabled());
        assertEquals("Find risks and rank them.", upgraded.get("risk-review").instructions());
        assertFalse(upgraded.views().getFirst().shippedChanged());

        upgraded.delete("risk-review");
        var restored = upgraded.views().getFirst();
        assertFalse(restored.enabled());
        assertEquals(SpecialistView.Origin.SHIPPED, restored.origin());
        assertEquals(409, assertThrows(SpecialistProblem.class, () -> upgraded.resolve(List.of("risk-review"))).status());

        upgraded.update(role("Find risks and rank them.", true));
        var turnedOff = upgraded.update(role("Find risks and rank them.", false));
        assertFalse(turnedOff.enabled());
        assertEquals(SpecialistView.Origin.SHIPPED, turnedOff.origin());
        assertEquals("[]", Files.readString(directory.resolve("specialists.json")));
    }

    private static SpecialistDefinition role(String instructions, boolean enabled) {
        return new SpecialistDefinition("risk-review", instructions, SpecialistsConfig.Tier.DEFAULT, enabled);
    }

    private static ShippedSpecialists shipped(String instructions) {
        return new ShippedSpecialists(List.of(new ShippedSpecialist("risk-review", "Finds risks", instructions,
                "Engineering", SCORE, true, List.of())));
    }

    private static ShippedSpecialists shippedOff(String instructions) {
        return new ShippedSpecialists(List.of(new ShippedSpecialist("risk-review", "Finds risks", instructions,
                "Everyday", SCORE, false, List.of())));
    }

    private SpecialistCatalog catalog() {
        return catalog(TestSettings.of(SpecialistsConfig.Tier.FALLBACK), new ShippedSpecialists(List.of()));
    }

    private SpecialistCatalog catalog(ShippedSpecialists shipped) {
        return catalog(TIERS, shipped);
    }

    private SpecialistCatalog catalog(SpecialistsConfig config, ShippedSpecialists shipped) {
        return new SpecialistCatalog(directory.resolve("specialists.json"), JsonMapper.builder().build(), config,
                new SecretRedactor(null) {
                    @Override
                    public String redact(String text) {
                        return text;
                    }
                }, VALIDATORS.getValidator(), shipped);
    }
}
