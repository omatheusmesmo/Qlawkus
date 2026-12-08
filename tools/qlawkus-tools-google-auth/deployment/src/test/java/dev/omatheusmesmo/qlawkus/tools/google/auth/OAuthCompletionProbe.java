package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Singleton;

import dev.omatheusmesmo.qlawkus.agent.OAuthCallbackCompletedEvent;

/** Records the completion events a finished authorization fires for the chat that started it. */
@Singleton
public class OAuthCompletionProbe {

    final List<OAuthCallbackCompletedEvent> seen = new CopyOnWriteArrayList<>();

    void onCompleted(@ObservesAsync OAuthCallbackCompletedEvent event) {
        seen.add(event);
    }
}
