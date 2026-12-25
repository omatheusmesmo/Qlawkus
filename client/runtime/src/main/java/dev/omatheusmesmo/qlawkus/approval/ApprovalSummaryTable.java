package dev.omatheusmesmo.qlawkus.approval;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.card.CardLanguage;

/**
 * An {@link ApprovalSummary} that answers from a table of tool name to effect. A tool bean keeps one static
 * table next to the tool and forwards {@code describe} to it, so a bean with several gated tools stays a
 * list of one-line sentences.
 */
public final class ApprovalSummaryTable implements ApprovalSummary {

    private final Map<String, Wording> byTool;

    private ApprovalSummaryTable(Map<String, Wording> byTool) {
        this.byTool = Map.copyOf(byTool);
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return describe(toolName, arguments, null);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return Optional.ofNullable(byTool.get(toolName)).map(wording -> wording.in(language).apply(arguments));
    }

    private record Wording(Function<JsonNode, ApprovalEffect> english,
            Function<JsonNode, ApprovalEffect> portuguese) {

        Function<JsonNode, ApprovalEffect> in(String language) {
            return CardLanguage.isPortuguese(language) ? portuguese : english;
        }
    }

    public static final class Builder {

        private final Map<String, Wording> byTool = new HashMap<>();

        private Builder() {
        }

        /** Describes {@code toolName} with the effect the function builds from the call's arguments. */
        public Builder tool(String toolName, Function<JsonNode, ApprovalEffect> effect) {
            return tool(toolName, effect, effect);
        }

        /** Describes {@code toolName} in English, and in Portuguese when the conversation is in Portuguese. */
        public Builder tool(String toolName, Function<JsonNode, ApprovalEffect> english,
                Function<JsonNode, ApprovalEffect> portuguese) {
            byTool.put(toolName, new Wording(english, portuguese));
            return this;
        }

        public ApprovalSummaryTable build() {
            return new ApprovalSummaryTable(byTool);
        }
    }
}
