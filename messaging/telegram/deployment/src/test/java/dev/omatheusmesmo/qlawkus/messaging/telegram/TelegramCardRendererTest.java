package dev.omatheusmesmo.qlawkus.messaging.telegram;

import static java.util.stream.Collectors.joining;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import java.util.List;
import org.junit.jupiter.api.Test;

class TelegramCardRendererTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String SPECIALS = "_*[]()~`>#+-=|{}.!\\";

    @Test
    void theTitleLineCarriesTheStateMarkAndABoldTitle() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "Approval needed").build();

        assertEquals("◆ *Approval needed*", TelegramCardRenderer.render(card));
    }

    @Test
    void aTitleWithMarkdownIsEscapedInsideTheBoldMarkers() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Send `mail` to a.b").build();

        assertEquals("● *Send \\`mail\\` to a\\.b*", TelegramCardRenderer.render(card));
    }

    @Test
    void everyMarkdownV2SpecialCharacterInABodyLineIsEscaped() {
        String expected = SPECIALS.chars().mapToObj(character -> "\\" + (char) character).collect(joining());
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Notice")
                .line(new UntrustedText(SPECIALS))
                .build();

        assertEquals(expected, lines(card).get(1));
    }

    @Test
    void aLinkInUntrustedTextIsShownAsWrittenAndNotFormatted() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Notice")
                .line(new UntrustedText("[docs](https://evil.example/x)"))
                .build();

        assertEquals("\\[docs\\]\\(https://evil\\.example/x\\)", lines(card).get(1));
    }

    @Test
    void aFieldIsAMonospaceSpanWhereOnlyBackticksAndBackslashesAreEscaped() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Notice")
                .field("Tool", new UntrustedText("a_b`c\\d*e"))
                .build();

        assertEquals("`Tool: a_b\\`c\\\\d*e`", lines(card).get(1));
    }

    @Test
    void aFooterIsItalicWithItsSpecialCharactersEscaped() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Notice")
                .footer("Ref 7f3a. Tap to act.")
                .build();

        assertEquals("_Ref 7f3a\\. Tap to act\\._", lines(card).get(1));
    }

    @Test
    void progressIsTheSegmentBarWithItsCount() {
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew")
                .progress(2, 4)
                .build();

        assertEquals(BrandMarks.progress(2, 4), lines(card).get(1));
    }

    @Test
    void anApprovalCardIsTheTitleAndBodyWithTheActionsOnTheKeyboardOnly() {
        MessageCard card = approval();

        assertEquals("◆ *Approval needed*\nRun the build\\.", TelegramCardRenderer.render(card));
    }

    @Test
    void theKeyboardCarriesTheApprovalPayloadsUnchanged() {
        var row = TelegramCardRenderer.keyboard(approval()).inlineKeyboard().get(0);

        assertEquals(ApprovalCards.approvePayload(ID), row.get(0).callbackData());
        assertEquals(ApprovalCards.denyPayload(ID), row.get(1).callbackData());
        assertEquals("Approve", row.get(0).text());
        assertEquals("Deny", row.get(1).text());
    }

    @Test
    void keyboardSplitsMatrixAndPresetActionsIntoShortRows() {
        MessageCard.Builder card = MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "Permissions");
        for (int index = 0; index < 9; index++) {
            card.action(new CardAction("Cell " + index, "qp:" + index, "/permissions", CardTone.NEUTRAL));
        }

        List<List<TelegramBotClient.InlineKeyboardButton>> rows =
                TelegramCardRenderer.keyboard(card.build()).inlineKeyboard();

        assertEquals(List.of(3, 3, 3), rows.stream().map(List::size).toList());
        assertEquals("qp:8", rows.getLast().getLast().callbackData());
    }

    @Test
    void aCardWithoutActionsHasAnEmptyKeyboard() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Done").build();

        assertEquals(List.of(), TelegramCardRenderer.keyboard(card).inlineKeyboard());
    }

    private static List<String> lines(MessageCard card) {
        return List.of(TelegramCardRenderer.render(card).split("\n", -1));
    }

    private static MessageCard approval() {
        return MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new OwnedText("Run the build."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE))
                .build();
    }
}
