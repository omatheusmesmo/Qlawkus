package dev.omatheusmesmo.qlawkus.messaging.slack;


import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SlackBlock(String type, Text text, List<Text> fields, List<Text> elements) {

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

    public record Text(String type, String text) {

        static Text plain(String value) {
            return new Text("plain_text", value);
        }

        static Text mrkdwn(String value) {
            return new Text("mrkdwn", value);
        }
    }
}
