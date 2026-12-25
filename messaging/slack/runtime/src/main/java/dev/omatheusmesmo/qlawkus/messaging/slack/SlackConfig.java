package dev.omatheusmesmo.qlawkus.messaging.slack;

import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.messaging.slack")
public interface SlackConfig {

    /**
     * Slack Bot Token obtained from the Slack App configuration (starts with xoxb-).
     */
    String botToken();

    /**
     * Signing secret of the Slack App (Basic Information, App Credentials). When set, every request to the
     * events endpoint and to the interactivity endpoint must carry a valid {@code X-Slack-Signature} made within
     * the last 5 minutes, and cards carry real Approve and Deny buttons. Without it the events endpoint accepts
     * unsigned requests as before, button presses are refused, and cards name the typed commands instead.
     */
    Optional<String> signingSecret();
}
