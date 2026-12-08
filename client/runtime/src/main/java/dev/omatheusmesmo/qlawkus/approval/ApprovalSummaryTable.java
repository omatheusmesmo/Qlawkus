package dev.omatheusmesmo.qlawkus.approval;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * An {@link ApprovalSummary} that answers from a table of tool name to effect. A tool bean keeps one static
 * table next to the tool and forwards {@code describe} to it, so a bean with several gated tools stays a
 * list of one-line sentences.
 */
public final class ApprovalSummaryTable implements ApprovalSummary {

    private final Map<String, Function<JsonNode, ApprovalEffect>> byTool;

    private ApprovalSummaryTable(Map<String, Function<JsonNode, ApprovalEffect>> byTool) {
        this.byTool = Map.copyOf(byTool);
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        Function<JsonNode, ApprovalEffect> effect = byTool.get(toolName);
        return effect == null ? Optional.empty() : Optional.of(effect.apply(arguments));
    }

    public static final class Builder {

        private final Map<String, Function<JsonNode, ApprovalEffect>> byTool = new HashMap<>();

        private Builder() {
        }

        /** Describes {@code toolName} with the effect the function builds from the call's arguments. */
        public Builder tool(String toolName, Function<JsonNode, ApprovalEffect> effect) {
            byTool.put(toolName, effect);
            return this;
        }

        public ApprovalSummaryTable build() {
            return new ApprovalSummaryTable(byTool);
        }
    }
}
