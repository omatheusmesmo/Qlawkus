package dev.omatheusmesmo.qlawkus.messaging.slack;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SlackBlock(String type, Text text, List<Text> fields, List<?> elements) {

    public static SlackBlock header(String plainTitle) {
        return new SlackBlock("header", Text.plain(plainTitle), null, null);
    }

    public static SlackBlock section(String markdown) {
        return new SlackBlock("section", Text.mrkdwn(markdown), null, null);
    }

    public static SlackBlock fields(List<String> markdown) {
        return new SlackBlock("section", null, markdown.stream().map(Text::mrkdwn).toList(), null);
    }

    public static SlackBlock context(List<String> markdown) {
        return new SlackBlock("context", null, null, markdown.stream().map(Text::mrkdwn).toList());
    }

    public static SlackBlock actions(List<Button> buttons) {
        return new SlackBlock("actions", null, null, buttons);
    }

    public record Text(String type, String text) {

        static Text plain(String value) {
            return new Text("plain_text", value);
        }

        static Text mrkdwn(String value) {
            return new Text("mrkdwn", value);
        }
    }

    /**
     * A button. {@code payload} is both its {@code action_id} and its {@code value}, so a press carries the
     * callback payload twice and the adapter can read either.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Button(String type, Text text, String style,
            @JsonProperty("action_id") String actionId, String value) {

        static Button of(String label, String payload, String style) {
            return new Button("button", Text.plain(label), style, payload, payload);
        }
    }
}
