package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
@JsonIgnoreProperties(ignoreUnknown = true)
public record WhatsAppEvent(
        String object,
        List<Entry> entry) {
    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entry(
            String id,
            List<Change> changes) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Change(
            Value value,
            String field) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Value(
            @JsonProperty("messaging_product") String messagingProduct,
            List<Contact> contacts,
            List<Message> messages) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Contact(
            @JsonProperty("wa_id") String waId,
            Profile profile) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Profile(String name) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            String id,
            String from,
            String type,
            Text text,
            Audio audio,
            InteractiveReply interactive,
            Reaction reaction) {
        public Message(String id, String from, String type, Text text, Audio audio, InteractiveReply interactive) {
            this(id, from, type, text, audio, interactive, null);
        }
    }

    /** A reaction to a message; {@code emoji} is empty or absent when it was taken away. */
    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reaction(@JsonProperty("message_id") String messageId, String emoji) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Text(String body) {
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Audio(@JsonProperty("id") String fileId) {
    }

    /** The reply to a button or a list row of an interactive message the agent sent. */
    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InteractiveReply(
            String type,
            @JsonProperty("button_reply") Reply buttonReply,
            @JsonProperty("list_reply") Reply listReply) {
        public Optional<String> replyId() {
            return Optional.ofNullable(buttonReply != null ? buttonReply : listReply).map(Reply::id);
        }
    }

    @RegisterForReflection
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reply(String id, String title) {
    }
}
