package dev.omatheusmesmo.qlawkus.it.console;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.console.management.CardView;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.test.junit.QuarkusTest;

/**
 * The console card fragment rendered for every kind and state, because the page tests only ever draw approvals.
 */
@QuarkusTest
class ConsoleCardTemplateTest {

    @Inject
    @Location("console/card.html")
    Template card;

    private String render(MessageCard message) {
        return card.data("card", CardView.from(message)).render();
    }

    @Test
    void everyKindAndStateKeepsItsClassKindAndMark() {
        for (CardKind kind : CardKind.values()) {
            for (CardState state : CardState.values()) {
                String html = render(MessageCard.builder(kind, state, "Title").build());
                String stateClass = state.name().toLowerCase(Locale.ROOT).replace('_', '-');
                String kindName = kind.name().toLowerCase(Locale.ROOT).replace('_', '-');
                assertTrue(html.contains("class=\"msg-card msg-card-" + stateClass + "\""), kind + "/" + state + ": " + html);
                assertTrue(html.contains("data-card-kind=\"" + kindName + "\""), kind + "/" + state + ": " + html);
                assertTrue(html.contains(BrandMarks.of(state)), kind + "/" + state + ": " + html);
                assertFalse(html.contains("msg-card-progress"), kind + "/" + state + ": " + html);
            }
        }
    }

    @Test
    void aFullCardDrawsLinesFieldsProgressAndFooter() {
        String html = render(MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew running")
                .line(new UntrustedText("research the topic"))
                .field(CardState.DONE, "Worker", new UntrustedText("reader"))
                .progress(1, 3)
                .footer("Crew abc")
                .build());

        assertTrue(html.contains("<strong class=\"msg-card-title\">Crew running</strong>"), html);
        assertTrue(html.contains("<p class=\"msg-card-line\">research the topic</p>"), html);
        assertTrue(html.contains("<dt><span aria-hidden=\"true\">" + BrandMarks.of(CardState.DONE) + "</span> Worker</dt>"),
                html);
        assertTrue(html.contains("<dd class=\"mono\">reader</dd>"), html);
        assertTrue(html.contains("class=\"msg-card-progress mono\""), html);
        assertTrue(html.contains("Crew abc"), html);
    }

    @Test
    void markdownHtmlLinksAndImagesInUntrustedTextStayInert() {
        String html = render(MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "Notice")
                .line(new UntrustedText(
                        "<img src=x onerror=alert(1)> **bold** [link](http://e.test) ![i](http://e.test/p.png)"))
                .field(CardState.WAITING, "Tool", new UntrustedText("<script>alert(1)</script>"))
                .build());

        assertFalse(html.contains("<img"), html);
        assertFalse(html.contains("<script"), html);
        assertFalse(html.contains("<a "), html);
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt; **bold** [link](http://e.test) ![i](http://e.test/p.png)"),
                html);
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), html);
    }
}
