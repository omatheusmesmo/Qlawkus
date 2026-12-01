package dev.omatheusmesmo.qlawkus.tools.google.auth;

import dev.omatheusmesmo.qlawkus.agent.OAuthCallbackCompletedEvent;
import jakarta.inject.Singleton;
import jakarta.enterprise.event.ObservesAsync;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records the completion events a finished authorization fires for the chat that started it. */
@Singleton
public class OAuthCompletionProbe {

    final List<OAuthCallbackCompletedEvent> seen = new CopyOnWriteArrayList<>();

    void onCompleted(@ObservesAsync OAuthCallbackCompletedEvent event) {
        seen.add(event);
    }
}
