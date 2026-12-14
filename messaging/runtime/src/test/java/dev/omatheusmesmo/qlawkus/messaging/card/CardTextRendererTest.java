package dev.omatheusmesmo.qlawkus.messaging.card;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CardTextRendererTest {

    private static final String ZWSP = "​";

    private static final MessageCard APPROVAL = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU,
                    "Approval needed")
            .field("Tool", new OwnedText("shell"))
            .field("Preview", new UntrustedText("rm -rf build"))
            .field("Expires", new OwnedText("2026-12-02T10:00:00Z"))
            .action(new CardAction("Approve", "qa:approve:7f3a", "/approve 7f3a", CardTone.POSITIVE))
            .action(new CardAction("Deny", "qa:deny:7f3a", "/deny 7f3a", CardTone.NEGATIVE))
            .build();

    private static final MessageCard CREW = MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew running")
            .line(new OwnedText("Research the release notes"))
            .progress(2, 4)
            .footer("crew 7f3a, 2m 10s")
            .build();

    private static final String UNTRUSTED = "**b** <i>h</i> [l](https://e.test) ![i](https://e.test/i.png)";

    @Test
    void aFieldWithAStateOpensWithThatStatesMark() {
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew running")
                .field(CardState.DONE, "Worker 1", new UntrustedText("changelog (DONE)"))
                .field("Worker 2", new UntrustedText("docs (QUEUED)"))
                .build();

        String text = CardTextRenderer.render(card, MessagingFormat.PLAIN_TEXT);

        assertEquals(List.of(CardTextRenderer.mark(CardState.WORKING) + " Crew running",
                CardTextRenderer.mark(CardState.DONE) + " Worker 1: changelog (DONE)",
                "Worker 2: docs (QUEUED)"), List.of(text.split("\n")));
    }

    private static MessageCard untrustedNote(String value) {
        return MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Note")
                .line(new UntrustedText(value))
                .build();
    }

    @Test
    void aFooterWhoseIdTheTypedCommandsAlreadyNameIsLeftOut() {
        MessageCard card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .footer("Request 7f3a")
                .action(new CardAction("Approve", "qa:approve:7f3a", "/approve 7f3a", CardTone.POSITIVE))
                .action(new CardAction("Deny", "qa:deny:7f3a", "/deny 7f3a", CardTone.NEGATIVE))
                .build();

        assertEquals("◆ Approval needed\n"
                + "Reply /approve 7f3a or /deny 7f3a.",
                CardTextRenderer.render(card, MessagingFormat.PLAIN_TEXT));
    }

    @Test
    void approvalCardAsPlainTextIsTheFallbackGoldenString() {
        assertEquals("◆ Approval needed\n"
                + "Tool: shell\n"
                + "Preview: rm -rf build\n"
                + "Expires: 2026-12-02T10:00:00Z\n"
                + "Reply /approve 7f3a or /deny 7f3a.",
                CardTextRenderer.render(APPROVAL, MessagingFormat.PLAIN_TEXT));
    }

    @Test
    void approvalCardInTelegramMarkdownEscapesEveryCodeOwnedAndUntrustedCharacter() {
        assertEquals("◆ *Approval needed*\n"
                + "Tool: shell\n"
                + "Preview: rm \\-rf build\n"
                + "Expires: 2026\\-12\\-02T10:00:00Z\n"
                + "Reply /approve 7f3a or /deny 7f3a\\.",
                CardTextRenderer.render(APPROVAL, MessagingFormat.TELEGRAM_MARKDOWN_V2));
    }

    @Test
    void crewCardWithProgressAndFooterIsGolden() {
        assertEquals("◐ Crew running\n"
                + "Research the release notes\n"
                + "▰▰▱▱ 2/4\n"
                + "crew 7f3a, 2m 10s",
                CardTextRenderer.render(CREW, MessagingFormat.PLAIN_TEXT));
    }

    @Test
    void heartbeatAlertIsGolden() {
        MessageCard alert = MessageCard.builder(CardKind.HEARTBEAT, CardState.NEEDS_YOU, "Heartbeat alert")
                .line(new UntrustedText("The calendar has a conflict at 10:00."))
                .build();

        assertEquals("◆ Heartbeat alert\nThe calendar has a conflict at 10:00.",
                CardTextRenderer.render(alert, MessagingFormat.PLAIN_TEXT));
    }

    @Test
    void taskFailureNoticeIsGolden() {
        MessageCard failure = MessageCard.builder(CardKind.TASK_FAILURE, CardState.FAILED, "Scheduled task failed")
                .line(new UntrustedText("Task daily-report failed while running."))
                .build();

        assertEquals("✕ Scheduled task failed\nTask daily-report failed while running.",
                CardTextRenderer.render(failure, MessagingFormat.PLAIN_TEXT));
    }

    @ParameterizedTest
    @CsvSource({
            "WORKING, ◐",
            "DONE, ●",
            "NEEDS_YOU, ◆",
            "FAILED, ✕",
            "WAITING, ○"
    })
    void eachStateIsMarkedWithItsBrandMark(CardState state, String mark) {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, state, "Title").build();

        assertEquals(mark + " Title", CardTextRenderer.render(card, MessagingFormat.PLAIN_TEXT));
    }

    @ParameterizedTest
    @CsvSource({
            "APPROVAL, Approval needed",
            "CREW, Crew finished",
            "HEARTBEAT, Heartbeat alert",
            "TASK_FAILURE, Scheduled task failed",
            "NOTICE, Notice",
            "QUESTION, Question"
    })
    void everyKindRendersItsTitleOnTheFirstLine(CardKind kind, String title) {
        MessageCard card = MessageCard.builder(kind, CardState.DONE, title).build();

        assertEquals("● " + title, CardTextRenderer.render(card, MessagingFormat.PLAIN_TEXT));
    }

    @Test
    void untrustedMarkdownHtmlLinkAndImageAreEscapedForTelegram() {
        assertEquals("○ *Note*\n"
                + "\\*\\*b\\*\\* <i\\>h</i\\> \\[l\\]\\(https://e\\.test\\) \\!\\[i\\]\\(https://e\\.test/i\\.png\\)",
                CardTextRenderer.render(untrustedNote(UNTRUSTED), MessagingFormat.TELEGRAM_MARKDOWN_V2));
    }

    @Test
    void untrustedMarkdownHtmlLinkAndImageAreEscapedForDiscord() {
        assertEquals("○ **Note**\n"
                + "\\*\\*b\\*\\* <i\\>h</i\\> \\[l\\]\\(https://e.test\\) !\\[i\\]\\(https://e.test/i.png\\)",
                CardTextRenderer.render(untrustedNote(UNTRUSTED), MessagingFormat.DISCORD_MARKDOWN));
    }

    @Test
    void untrustedMarkdownHtmlLinkAndImageAreEscapedForSlack() {
        assertEquals("○ *Note*\n"
                + "*" + ZWSP + "*" + ZWSP + "b" + "*" + ZWSP + "*" + ZWSP + " &lt;i&gt;h&lt;/i&gt; "
                + "[l](https://e.test) ![i](https://e.test/i.png)",
                CardTextRenderer.render(untrustedNote(UNTRUSTED), MessagingFormat.SLACK_MARKDOWN));
    }

    @Test
    void untrustedMarkdownHtmlLinkAndImageAreEscapedForWhatsApp() {
        assertEquals("○ *Note*\n"
                + "*" + ZWSP + "*" + ZWSP + "b" + "*" + ZWSP + "*" + ZWSP + " <i>h</i> "
                + "[l](https://e.test) ![i](https://e.test/i.png)",
                CardTextRenderer.render(untrustedNote(UNTRUSTED), MessagingFormat.WHATSAPP_HTML));
    }

    @Test
    void plainTextFormatLeavesUntrustedTextAsItIs() {
        assertEquals("○ Note\n" + UNTRUSTED,
                CardTextRenderer.render(untrustedNote(UNTRUSTED), MessagingFormat.PLAIN_TEXT));
    }
}
