package dev.omatheusmesmo.qlawkus.messaging.slack;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * The part of a Slack interactivity payload the adapter reads: who pressed which button in which channel.
 * Everything else in the payload is ignored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@RegisterForReflection
public record SlackInteraction(String type, User user, Channel channel, List<Action> actions) {

    public static final String TYPE_BLOCK_ACTIONS = "block_actions";

    @JsonIgnoreProperties(ignoreUnknown = true)
    @RegisterForReflection
    public record User(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @RegisterForReflection
    public record Channel(String id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @RegisterForReflection
    public record Action(@JsonProperty("action_id") String actionId, String value) {
    }
}
