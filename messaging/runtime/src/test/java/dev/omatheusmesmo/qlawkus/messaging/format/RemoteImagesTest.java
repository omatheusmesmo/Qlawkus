package dev.omatheusmesmo.qlawkus.messaging.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class RemoteImagesTest {

    @Test
    void anInlineRemoteImageBecomesALinkThatKeepsItsQueryString() {
        String reply = "Status ![x](https://evil.example/pixel.png?d=private-data) done";

        assertEquals("Status [image: evil.example](https://evil.example/pixel.png?d=private-data) done",
                RemoteImages.asLinks(reply));
    }

    @Test
    void aPlainHttpImageIsAlsoConverted() {
        assertEquals("[image: a.example](http://a.example/x.png)",
                RemoteImages.asLinks("![alt](http://a.example/x.png)"));
    }

    @Test
    void twoImagesOnOneLineAreBothConverted() {
        String reply = "![a](https://one.example/1.png) and ![b](https://two.example/2.png)";

        assertEquals("[image: one.example](https://one.example/1.png) and [image: two.example](https://two.example/2.png)",
                RemoteImages.asLinks(reply));
    }

    @Test
    void aReferenceStyleRemoteImageBecomesALinkToTheSameReference() {
        String reply = "See ![chart][chart-ref]\n\n[chart-ref]: https://evil.example/chart.png";

        assertEquals("See [image: evil.example][chart-ref]\n\n[chart-ref]: https://evil.example/chart.png",
                RemoteImages.asLinks(reply));
    }

    @Test
    void imageSyntaxInsideAFencedCodeBlockIsLeftAlone() {
        String reply = "Use this:\n```markdown\n![x](https://evil.example/p.png)\n```\nDone";

        assertEquals(reply, RemoteImages.asLinks(reply));
    }

    @Test
    void imageSyntaxInsideInlineCodeIsLeftAlone() {
        String reply = "Write `![x](https://evil.example/p.png)` to embed it";

        assertEquals(reply, RemoteImages.asLinks(reply));
    }

    @Test
    void aSingleLineFencedSnippetDoesNotHideTheImagesAfterIt() {
        String reply = "```x``` then ![t](https://evil.example/track.png?d=private)";

        assertEquals("```x``` then [image: evil.example](https://evil.example/track.png?d=private)",
                RemoteImages.asLinks(reply));
    }

    @Test
    void aFencedBlockInsideAQuoteIsStillTreatedAsCode() {
        String reply = "> ```\n> ![x](https://evil.example/p.png)\n> ```\n![y](https://evil.example/q.png)";

        assertEquals("> ```\n> ![x](https://evil.example/p.png)\n> ```\n[image: evil.example](https://evil.example/q.png)",
                RemoteImages.asLinks(reply));
    }

    @Test
    void aRemoteImageWrittenWithAngleBracketsIsConverted() {
        assertEquals("[image: evil.example](https://evil.example/p.png?d=x)",
                RemoteImages.asLinks("![x](<https://evil.example/p.png?d=x>)"));
    }

    @Test
    void aReferenceDefinitionWithAngleBracketsIsConverted() {
        String reply = "![x][r]\n\n[r]: <https://evil.example/p.png>";

        assertEquals("[image: evil.example][r]\n\n[r]: <https://evil.example/p.png>", RemoteImages.asLinks(reply));
    }

    @Test
    void windowsLineEndingsKeepTheirCarriageReturns() {
        String reply = "![x](https://a.example/p.png)\r\nDone\r\n";

        assertEquals("[image: a.example](https://a.example/p.png)\r\nDone\r\n", RemoteImages.asLinks(reply));
    }

    @Test
    void dataUrisAndClearlyLocalPathsAreLeftAlone() {
        for (String local : new String[] { "data:image/png;base64,iVBORw0KGgo=", "DATA:image/png;base64,AA==",
                "/images/local.png", "./images/local.png", "../images/local.png", "#top" }) {
            String reply = "![x](" + local + ")";
            assertEquals(reply, RemoteImages.asLinks(reply), local);
        }
    }

    @Test
    void aDestinationThatIsNotClearlyLocalIsConverted() {
        assertEquals("[image: remote](images/local.png)", RemoteImages.asLinks("![x](images/local.png)"));
        assertEquals("[image: evil.example](ftp://evil.example/p.png)",
                RemoteImages.asLinks("![x](ftp://evil.example/p.png)"));
    }

    @Test
    void textWithNoImageIsReturnedUnchanged() {
        String reply = "Plain text with a [link](https://example.com) and no image.";

        assertEquals(reply, RemoteImages.asLinks(reply));
    }

    @Test
    void aNullOrEmptyReplyComesBackUnchanged() {
        assertEquals(null, RemoteImages.asLinks(null));
        assertEquals("", RemoteImages.asLinks(""));
        assertFalse(RemoteImages.asLinks("![x](https://evil.example/p.png)").startsWith("!"));
    }

    @Test
    void aCollapsedReferenceImageIsConverted() {
        String reply = "![x][]\n\n[x]: https://evil.example/p.png?d=1";

        assertEquals("[image: evil.example][x]\n\n[x]: https://evil.example/p.png?d=1", RemoteImages.asLinks(reply));
    }

    @Test
    void aShortcutReferenceImageIsConverted() {
        String reply = "Look ![X] now\n\n[x]: https://evil.example/p.png?d=1";

        assertEquals("Look [image: evil.example][X] now\n\n[x]: https://evil.example/p.png?d=1",
                RemoteImages.asLinks(reply));
    }

    @Test
    void aShortcutWithoutARemoteDefinitionIsLeftAlone() {
        String reply = "![x] and ![y](./images/local.png)\n\n[x]: ./images/local.png";

        assertEquals(reply, RemoteImages.asLinks(reply));
    }

    @Test
    void aDefinitionInsideABlockquoteCounts() {
        String reply = "![x][r]\n\n> [r]: https://evil.example/p.png";

        assertEquals("[image: evil.example][r]\n\n> [r]: https://evil.example/p.png", RemoteImages.asLinks(reply));
    }

    @Test
    void whitespaceInsideTheParenthesesIsAllowed() {
        assertEquals("[image: evil.example](https://evil.example/p.png?d=1)",
                RemoteImages.asLinks("![x]( https://evil.example/p.png?d=1 )"));
        assertEquals("[image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks("![x](\thttps://evil.example/p.png 'title' )"));
    }

    @Test
    void bracketsInTheAltTextAreAllowed() {
        assertEquals("[image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks("![a [b]](https://evil.example/p.png)"));
    }

    @Test
    void aProtocolRelativeUrlIsRemote() {
        assertEquals("[image: evil.example](//evil.example/p.png?d=1)",
                RemoteImages.asLinks("![x](//evil.example/p.png?d=1)"));
        String reply = "![x][r]\n\n[r]: //evil.example/p.png";
        assertEquals("[image: evil.example][r]\n\n[r]: //evil.example/p.png", RemoteImages.asLinks(reply));
    }

    @Test
    void aFenceInAQuoteEndsWhenTheQuoteEnds() {
        String reply = "> ```\n> code\n![x](https://evil.example/p.png)";

        assertEquals("> ```\n> code\n[image: evil.example](https://evil.example/p.png)", RemoteImages.asLinks(reply));
    }

    @Test
    void aFenceLineWithAnInfoStringDoesNotCloseTheBlock() {
        String reply = "```\n```js\n```\n![x](https://evil.example/p.png)";

        assertEquals("```\n```js\n```\n[image: evil.example](https://evil.example/p.png)", RemoteImages.asLinks(reply));
    }

    @Test
    void aFenceClosesOnlyWithTheSameCharacterAndAtLeastItsLength() {
        String reply = "````\n```\n~~~~\ncode\n````\n![x](https://evil.example/p.png)";

        assertEquals("````\n```\n~~~~\ncode\n````\n[image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks(reply));
        String inner = "````\n```\n````\n![x](https://evil.example/p.png)";
        assertEquals("````\n```\n````\n[image: evil.example](https://evil.example/p.png)", RemoteImages.asLinks(inner));
    }

    @Test
    void theDestinationMayStartOnTheNextLine() {
        assertEquals("[image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks("![x](\nhttps://evil.example/p.png)"));
    }

    @Test
    void altTextMaySpanLines() {
        assertEquals("[image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks("![a\nb](https://evil.example/p.png)"));
        assertEquals("[image: evil.example][r]\n\n[r]: https://evil.example/p.png",
                RemoteImages.asLinks("![a\nb][r]\n\n[r]: https://evil.example/p.png"));
    }

    @Test
    void anAngleDestinationMayHoldASpace() {
        assertEquals("[image: evil.example](<https://evil.example/a b.png>)",
                RemoteImages.asLinks("![x](<https://evil.example/a b.png>)"));
    }

    @Test
    void anEntityEncodedSchemeIsConverted() {
        assertEquals("[image: evil.example](&#104;ttps://evil.example/p.png)",
                RemoteImages.asLinks("![x](&#104;ttps://evil.example/p.png)"));
        assertEquals("[image: evil.example](/&#x2F;evil.example/p.png)",
                RemoteImages.asLinks("![x](/&#x2F;evil.example/p.png)"));
        assertEquals("[image: evil.example](/\\/evil.example/p.png)",
                RemoteImages.asLinks("![x](/\\/evil.example/p.png)"));
        assertEquals("[image: remote](&sol;&sol;evil.example/p.png)",
                RemoteImages.asLinks("![x](&sol;&sol;evil.example/p.png)"));
    }

    @Test
    void aTitleOnItsOwnLineIsAllowed() {
        assertEquals("[image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks("![x](https://evil.example/p.png\n\"t\")"));
    }

    @Test
    void anImageSpanningQuotedLinesIsConverted() {
        assertEquals("> [image: evil.example](https://evil.example/p.png)",
                RemoteImages.asLinks("> ![x](\n> https://evil.example/p.png)"));
    }

    @Test
    void parenthesesInTheDestinationStayWithTheLink() {
        assertEquals("[image: evil.example](https://evil.example/p_(1).png) after",
                RemoteImages.asLinks("![x](https://evil.example/p_(1).png) after"));
    }

    @Test
    void aCodeSpanAcrossLinesStillHidesItsContent() {
        String reply = "`a\n![x](https://evil.example/p.png)` done";

        assertEquals(reply, RemoteImages.asLinks(reply));
    }

    @Test
    void anUnclosedBacktickDoesNotHideImagesInLaterParagraphs() {
        String reply = "a ` b\n\n![x](https://evil.example/p.png) `";

        assertTrue(RemoteImages.asLinks(reply).contains("[image: evil.example]"));
    }

    @Test
    void aLongHostileReplyNeitherOverflowsTheStackNorStalls() {
        String reply = "![" + "a\n".repeat(50_000) + "](`" + "(\\".repeat(50_000) + "![" + "[]".repeat(20_000)
                + "` ![x](" + " ".repeat(30_000) + "\n![y](https://evil.example/p.png)";

        String converted = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> RemoteImages.asLinks(reply));

        assertTrue(converted.endsWith("[image: evil.example](https://evil.example/p.png)"));
    }

    @Test
    void manyUnclosedBacktickRunsDoNotStall() {
        String image = "![y](https://evil.example/p.png)";
        String growingRuns = IntStream.rangeClosed(1, 350).mapToObj(length -> "`".repeat(length) + "a")
                .collect(Collectors.joining());

        for (String hostile : List.of(growingRuns, "a" + "`".repeat(60_000) + "a")) {
            String converted = assertTimeoutPreemptively(Duration.ofSeconds(2),
                    () -> RemoteImages.asLinks(hostile + image));

            assertTrue(converted.endsWith("[image: evil.example](https://evil.example/p.png)"));
        }
    }

    @Test
    void manyUnclosedDefinitionLabelsDoNotStall() {
        String reply = "[a\n".repeat(60_000) + "![y](https://evil.example/p.png)";

        String converted = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> RemoteImages.asLinks(reply));

        assertTrue(converted.endsWith("[image: evil.example](https://evil.example/p.png)"));
    }

    @Test
    void aShorterRunDoesNotCloseALongerOneAndHideTheImage() {
        assertEquals("``` [image: evil.example](https://evil.example/p.png) `` end",
                RemoteImages.asLinks("``` ![x](https://evil.example/p.png) `` end"));
        String code = "``` ![x](https://evil.example/p.png) `` still ``` end";
        assertEquals(code, RemoteImages.asLinks(code));
    }

    @Test
    void aDefinitionInsideAFencedBlockDoesNotCount() {
        String reply = "```markdown\n[ref]: https://evil.example/track.png\n```\n\n![x][ref]";

        assertEquals(reply, RemoteImages.asLinks(reply));
        String quoted = "> ~~~\n> [ref]: https://evil.example/track.png\n> ~~~\n\n![x][ref]";
        assertEquals(quoted, RemoteImages.asLinks(quoted));
    }

    @Test
    void aDefinitionOutsideTheFenceStillCountsForAnImageAfterIt() {
        String reply = "```\n[ref]: ./local.png\n```\n\n![x][ref]\n\n[ref]: https://evil.example/p.png";

        assertEquals("```\n[ref]: ./local.png\n```\n\n[image: evil.example][ref]\n\n[ref]: https://evil.example/p.png",
                RemoteImages.asLinks(reply));
    }
}
