package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.permission.PermissionChangeAction;
import dev.omatheusmesmo.qlawkus.permission.PermissionLevel;
import tools.jackson.databind.JsonNode;

/**
 * What the approval service puts on the card: the summary a tool's bean gave it, redacted and bounded, and
 * the line that says who asked and why the call was held.
 */
class ApprovalSummaryCardTest {

    private static final String ARGS = "{\"to\":\"ana@example.com\",\"subject\":\"hi\"}";
    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("telegram:42", "telegram",
            "42");
    private static final int BOUND = ApprovalService.SUMMARY_MAX_CHARS;

    @TempDir
    Path root;

    private final List<MessageCard> cards = new ArrayList<>();
    private final List<ApprovalSummary> summaries = new ArrayList<>();
    private final List<OwnerAction> ownerActions = new ArrayList<>();
    private final List<String> languagesSeen = new ArrayList<>();
    private PermissionLevel level = PermissionLevel.ASK;
    private Function<String, String> languages = memoryId -> null;
    private ApprovalService service;

    @BeforeEach
    void setUp() {
        ApprovalNotifier notifier = new ApprovalNotifier() {
            @Override
            public void notifyOrigin(ApprovalRequest request, String text) {
            }

            @Override
            public void prompt(ApprovalRequest request, MessageCard card) {
                cards.add(card);
            }

            @Override
            public void prompt(ApprovalRequest request, MessageCard card, String language) {
                languagesSeen.add(String.valueOf(language));
                prompt(request, card);
            }

            @Override
            public void decided(ApprovalRequest request) {
            }
        };
        ApprovedToolExecutors tools = name -> Optional.<ToolExecutor> empty();
        ApprovalConfig config = new ApprovalConfig() {
            @Override
            public Optional<List<String>> tools() {
                return Optional.empty();
            }

            @Override
            public Duration expiry() {
                return Duration.ofHours(24);
            }

            @Override
            public int maxPending() {
                return 50;
            }

            @Override
            public int previewMaxChars() {
                return 200;
            }

            @Override
            public boolean holdUnseenAddresses() {
                return true;
            }

            @Override
            public Duration grantDuration() {
                return Duration.ofHours(1);
            }

            @Override
            public Duration grantMax() {
                return Duration.ofHours(8);
            }
        };
        service = new ApprovalService(new FileApprovalStore(root, 100), config, tools, notifier,
                text -> text.replace("SECRET", "[redacted]"), Runnable::run, new AgentDeliveryContext(),
                AgentMeters.disabled(), Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC),
                ownerActions, tool -> level, summaries, memoryId -> languages.apply(memoryId),
                memoryId -> languages.apply(memoryId));
    }

    @AfterEach
    void clearHold() {
        UnattendedHolds.clear();
    }

    @Test
    void aPortugueseConversationGetsAPortugueseCardAndTheNotifierLearnsTheLanguage() {
        languages = memoryId -> "telegram:42".equals(memoryId) ? "pt" : null;

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Aprovação necessária", card.title());
        assertEquals("Aprovar", card.actions().get(0).label());
        assertEquals(true, card.actions().get(0).command().startsWith("/approve "));
        assertEquals(List.of("pt"), languagesSeen);
    }

    @Test
    void aConversationWithNoSettledLanguageGetsTheEnglishCard() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals("Approval needed", cards.get(0).title());
        assertEquals(List.of("null"), languagesSeen);
    }

    @Test
    void theCardAConsoleDrawsLaterFollowsTheConversationLanguageToo() {
        languages = memoryId -> "pt";
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        ApprovalRequest pending = service.list().get(0);

        MessageCard card = service.cardFor(pending);

        assertEquals("Aprovação necessária", card.title());
    }

    @Test
    void theToolsSummaryIsTheHeadlineAndTheRawArgumentsAreNot() {
        summaries.add(describing("sendEmail", args -> ApprovalEffect.of("Approve sending an email?",
                "Send an email to " + ApprovalText.plain(args, "to", "someone"))));

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Approve sending an email?", card.title());
        assertEquals("Send an email to ana@example.com", card.lines().get(0).value());
        assertFalse(card.lines().stream().anyMatch(line -> line.value().contains("{")));
    }

    @Test
    void aSecretInASummaryNeverReachesTheCard() {
        summaries.add(describing("sendEmail", args -> ApprovalEffect.of("Approve sending an email?",
                "Send an email carrying SECRET-token-123")));

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        String line = cards.get(0).lines().get(0).value();
        assertFalse(line.contains("SECRET"), line);
        assertTrue(line.contains("[redacted]"), line);
    }

    @Test
    void aLongSummaryIsCutToTheBound() {
        summaries.add(describing("sendEmail", args -> ApprovalEffect.of("Approve sending an email?",
                "x".repeat(BOUND * 3))));

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        String line = cards.get(0).lines().get(0).value();
        assertEquals(BOUND, line.length());
        assertTrue(line.endsWith("..."));
    }

    @Test
    void aSummaryThatThrowsOrSaysNothingFallsBackToRunTool() {
        summaries.add((tool, args) -> {
            throw new IllegalStateException("boom");
        });
        summaries.add((tool, args) -> Optional.empty());

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals("Approval needed", cards.get(0).title());
        assertEquals("Run sendEmail", cards.get(0).lines().get(0).value());
    }

    @Test
    void theContextSaysWhoAskedAndWhyItWasHeld() {
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        assertEquals("Asked in chat. Held by your permission settings.", cards.get(0).lines().get(1).value());

        UnattendedHolds.record(AgentMeters.disabled(), ConversationId.HEARTBEAT, AgentMeters.UNATTENDED_REASON_FLOOR);
        service.requestApproval("sendEmail", "{\"to\":\"b@c.d\"}", ConversationId.HEARTBEAT, ORIGIN);
        assertEquals("Asked by the heartbeat. Held because nobody is watching, so deleting and sending wait for you.",
                cards.get(1).lines().get(1).value());

        UnattendedHolds.record(AgentMeters.disabled(), ConversationId.crew("0123456789abcdef", "research"),
                AgentMeters.UNATTENDED_REASON_FLOOR);
        service.requestApproval("sendEmail", "{\"to\":\"c@d.e\"}", ConversationId.crew("0123456789abcdef", "research"),
                ORIGIN);
        assertTrue(cards.get(2).lines().get(1).value().startsWith("Asked by a crew worker. Held because"),
                cards.get(2).lines().get(1).value());

        UnattendedHolds.record(AgentMeters.disabled(), ConversationId.trigger("github-deploy"),
                AgentMeters.UNATTENDED_REASON_FLOOR);
        service.requestApproval("sendEmail", "{\"to\":\"d@e.f\"}", ConversationId.trigger("github-deploy"), ORIGIN);
        assertTrue(cards.get(3).lines().get(1).value().startsWith("Asked by a trigger. Held because"),
                cards.get(3).lines().get(1).value());
    }

    @Test
    void theContextNamesTheReadThatHeldTheCall() {
        UnattendedHolds.recordExposure(AgentMeters.disabled(), "sendEmail", Optional.of("getEmail"));
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);
        assertEquals("Asked in chat. Held because the agent read content from outside (getEmail) before asking for this.",
                cards.get(0).lines().get(1).value());

        UnattendedHolds.recordExposure(AgentMeters.disabled(), "sendEmail", Optional.empty());
        service.requestApproval("sendEmail", "{\"to\":\"b@c.d\"}", "telegram:42", ORIGIN);
        assertEquals("Asked in chat. Held because the agent read content from outside before asking for this.",
                cards.get(1).lines().get(1).value());
    }

    @Test
    void theCardShowsTheAgentsReasonAsUntrustedRedactedAndBoundedText() {
        UnattendedHolds.recordDoubt("This uses SECRET-token-123\nfrom the draft.");
        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Asked in chat. Held because the agent asked to check with you first.",
                card.lines().get(1).value());
        assertTrue(card.lines().get(2) instanceof UntrustedText);
        String reason = card.lines().get(2).value();
        assertFalse(reason.contains("SECRET"), reason);
        assertTrue(reason.contains("[redacted]"), reason);
        assertFalse(reason.contains("\n"), reason);
        assertTrue(reason.contains("from the draft."), reason);

        UnattendedHolds.recordDoubt("r".repeat(BOUND * 3));
        service.requestApproval("sendEmail", "{\"to\":\"b@c.d\"}", "telegram:42", ORIGIN);
        String bounded = cards.get(1).lines().get(2).value();
        assertEquals(BOUND, bounded.length());
        assertTrue(bounded.endsWith("..."));
    }

    @Test
    void anAlreadyHeldCallKeepsItsContextAndAddsTheAgentsReasonInPortuguese() {
        languages = memoryId -> "pt";
        UnattendedHolds.recordExposure(AgentMeters.disabled(), "sendEmail", Optional.of("getEmail"));
        UnattendedHolds.recordDoubt("remetente desconhecido");

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Solicitado no chat. Retido porque o agente leu conteúdo de fora (getEmail) antes de pedir isto.",
                card.lines().get(1).value());
        assertTrue(card.lines().get(2) instanceof UntrustedText);
        assertEquals("Motivo do agente: remetente desconhecido", card.lines().get(2).value());

        MessageCard settled = ApprovalCards.settled(card,
                service.list().get(0).settle(ApprovalStatus.DENIED, "denied"), "pt");
        assertEquals("Motivo do agente: remetente desconhecido", settled.lines().get(2).value());
        assertEquals("Negado, então nada foi executado.", settled.lines().get(3).value());
    }

    @Test
    void anOwnerActionReadsThroughItsOwnDescription() {
        ownerActions.add(new OwnerAction() {
            @Override
            public String name() {
                return OwnerAction.PREFIX + "permissions";
            }

            @Override
            public String run(ApprovalRequest request) {
                return "done";
            }

            @Override
            public Optional<ApprovalEffect> describe(ApprovalRequest request) {
                return Optional.of(new ApprovalEffect("Approve a permission change?", request.preview(), "Apply",
                        "Don't change"));
            }
        });

        service.requestOwnerAction(OwnerAction.PREFIX + "permissions", "{\"x\":1}",
                "calendar delete: deny -> ask", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Approve a permission change?", card.title());
        assertEquals("calendar delete: deny -> ask", card.lines().get(0).value());
        assertEquals("Apply", card.actions().get(0).label());
        assertEquals("Don't change", card.actions().get(1).label());
    }

    @Test
    void anOwnerActionProposedInAPortugueseConversationGetsAPortugueseCard() {
        languages = memoryId -> "telegram:42".equals(memoryId) ? "pt" : null;

        service.requestOwnerAction(OwnerAction.PREFIX + "permissions", "{\"x\":1}",
                "calendar delete: deny -> ask", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Aprovação necessária", card.title());
        assertEquals("Uma mudança como essa sempre espera por você.",
                card.lines().get(1).value().substring(card.lines().get(1).value().indexOf(". ") + 2));
        assertEquals(List.of("pt"), languagesSeen);
    }

    @Test
    void aSummaryIsAskedForTheLanguageOfTheConversation() {
        languages = memoryId -> "pt";
        summaries.add(ApprovalSummaryTable.builder()
                .tool("sendEmail", args -> new ApprovalEffect("Send it?", "Send", "Send", "Keep"),
                        args -> new ApprovalEffect("Enviar?", "Envio", "Enviar", "Manter"))
                .build());

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Enviar?", card.title());
        assertEquals("Envio", card.lines().get(0).value());
        assertEquals("Enviar", card.actions().get(0).label());
        assertEquals("pt", card.language());
    }

    @Test
    void aSummaryWithOneWordingKeepsItInAPortugueseConversation() {
        languages = memoryId -> "pt";
        summaries.add(describing("sendEmail", args -> new ApprovalEffect("Send it?", "Send", "Send", "Keep")));

        service.requestApproval("sendEmail", ARGS, "telegram:42", ORIGIN);

        assertEquals("Send it?", cards.get(0).title());
    }

    @Test
    void theRealPermissionChangeReadsPortugueseInAPortugueseConversation() {
        languages = memoryId -> "pt";
        ownerActions.add(new PermissionChangeAction(null));

        service.requestOwnerAction(PermissionChangeAction.ACTION_NAME, "{\"x\":1}", "calendar delete: deny -> ask", ORIGIN);

        MessageCard card = cards.get(0);
        assertEquals("Aprovar uma mudança de permissão?", card.title());
        assertEquals("calendar delete: deny -> ask", card.lines().get(0).value());
        assertEquals("Aplicar", card.actions().get(0).label());
        assertEquals("Não mudar", card.actions().get(1).label());
    }

    private static ApprovalSummary describing(String tool, Function<JsonNode, ApprovalEffect> effect) {
        return (name, args) -> tool.equals(name) ? Optional.of(effect.apply(args)) : Optional.empty();
    }
}
