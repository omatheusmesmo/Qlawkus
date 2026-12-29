package dev.omatheusmesmo.qlawkus.approval;

import com.fasterxml.jackson.databind.JsonNode;

/** Small helpers for writing an {@link ApprovalSummary} from a call's JSON arguments. */
public final class ApprovalText {

    public static final int FIELD_MAX = 80;
    private static final String ELLIPSIS = "...";

    private ApprovalText() {
    }

    /** The text of a field with line breaks flattened, or an empty string when it is absent or not text. */
    public static String text(JsonNode arguments, String field) {
        JsonNode value = arguments == null ? null : arguments.get(field);
        if (value == null || value.isNull() || !value.isValueNode()) {
            return "";
        }
        return value.asText().replaceAll("\\s+", " ").strip();
    }

    /** The text cut to {@link #FIELD_MAX} characters, ending in an ellipsis when it was longer. */
    public static String clip(String text) {
        return text.length() <= FIELD_MAX ? text : text.substring(0, FIELD_MAX - ELLIPSIS.length()) + ELLIPSIS;
    }

    /** The field as a short quoted phrase, or {@code fallback} when it is absent. */
    public static String quoted(JsonNode arguments, String field, String fallback) {
        String value = text(arguments, field);
        return value.isEmpty() ? fallback : "\"" + clip(value) + "\"";
    }

    /**
     * The field quoted in full, or {@code fallback} when it is absent. For a text the owner has to read to decide, so put
     * it last: the card cuts a line that is too long at the end.
     */
    public static String whole(JsonNode arguments, String field, String fallback) {
        String value = text(arguments, field);
        return value.isEmpty() ? fallback : "\"" + value + "\"";
    }

    /** The field as a short plain phrase, or {@code fallback} when it is absent. */
    public static String plain(JsonNode arguments, String field, String fallback) {
        String value = text(arguments, field);
        return value.isEmpty() ? fallback : clip(value);
    }
}
