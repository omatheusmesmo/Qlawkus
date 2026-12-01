package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Optional;

@JsonIgnoreProperties(ignoreUnknown = true)
public record WhatsAppEvent(
        String object,
        List<Entry> entry
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(
            String id,
            List<Change> changes
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Change(
            Value value,
            String field
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Value(
            @JsonProperty("messaging_product") String messagingProduct,
            List<Contact> contacts,
            List<Message> messages
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Contact(
            @JsonProperty("wa_id") String waId,
            Profile profile
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Profile(String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            String id,
            String from,
            String type,
            Text text,
            Audio audio,
            InteractiveReply interactive
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Text(String body) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Audio(@JsonProperty("id") String fileId) {}

    /** The reply to a button or a list row of an interactive message the agent sent. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InteractiveReply(
            String type,
            @JsonProperty("button_reply") Reply buttonReply,
            @JsonProperty("list_reply") Reply listReply
    ) {
        public Optional<String> replyId() {
            return Optional.ofNullable(buttonReply != null ? buttonReply : listReply).map(Reply::id);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reply(String id, String title) {}
}
