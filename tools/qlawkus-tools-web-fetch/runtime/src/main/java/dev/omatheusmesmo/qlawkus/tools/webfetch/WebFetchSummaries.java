package dev.omatheusmesmo.qlawkus.tools.webfetch;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/**
 * How a held page read looks on an approval card. The address is what the owner decides about, so a long one keeps its
 * start, which names the site, and its end, where the data it carries usually is.
 */
final class WebFetchSummaries {

    private static final int HEAD = 90;
    private static final int TAIL = 70;
    private static final String CUT = " ... ";

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("fetchUrl",
                    args -> new ApprovalEffect("Approve opening a web address?", "Open " + address(args, "a web address"),
                            "Open", "Don't open"),
                    args -> new ApprovalEffect("Aprovar a abertura de um endereço web?",
                            "Abrir " + address(args, "um endereço web"), "Abrir", "Não abrir"))
            .build();

    private WebFetchSummaries() {
    }

    private static String address(JsonNode arguments, String fallback) {
        String url = ApprovalText.text(arguments, "url");
        if (url.isEmpty()) {
            return fallback;
        }
        return "\"" + (url.length() <= HEAD + TAIL ? url
                : url.substring(0, HEAD) + CUT + url.substring(url.length() - TAIL)) + "\"";
    }
}
