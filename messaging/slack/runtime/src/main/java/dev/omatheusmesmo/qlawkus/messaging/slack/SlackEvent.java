package dev.omatheusmesmo.qlawkus.messaging.slack;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.quarkus.runtime.annotations.RegisterForReflection;

@JsonIgnoreProperties(ignoreUnknown = true)
@RegisterForReflection
public record SlackEvent(
        String type,
        String challenge,
        @JsonProperty("team_id") String teamId,
        @JsonProperty("event") InnerEvent event) {
    public static final String TYPE_URL_VERIFICATION = "url_verification";
    public static final String TYPE_EVENT_CALLBACK = "event_callback";
    public static final String TYPE_REACTION_ADDED = "reaction_added";
    public static final String TYPE_REACTION_REMOVED = "reaction_removed";

    @JsonIgnoreProperties(ignoreUnknown = true)
    @RegisterForReflection
    public record InnerEvent(
            String type,
            String user,
            String text,
            String channel,
            @JsonProperty("channel_type") String channelType,
            @JsonProperty("thread_ts") String threadTs,
            String ts,
            String reaction,
            Item item) {
        public InnerEvent(String type, String user, String text, String channel, String channelType, String threadTs,
                String ts) {
            this(type, user, text, channel, channelType, threadTs, ts, null, null);
        }
    }

    /** What a reaction is on. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @RegisterForReflection
    public record Item(String type, String channel, String ts) {
    }
}
