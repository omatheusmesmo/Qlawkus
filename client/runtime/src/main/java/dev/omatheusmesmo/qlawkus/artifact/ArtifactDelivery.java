package dev.omatheusmesmo.qlawkus.artifact;

import io.smallrye.mutiny.Uni;

/** Optional transport for sending a registered artifact to its bound conversation. */
public interface ArtifactDelivery {

    Uni<Void> send(String providerId, String chatId, ArtifactLibrary.Content content);

    /** An adapter that only knows the parent chat cannot safely deliver a thread's file. */
    default Uni<Void> send(String providerId, String chatId, String threadId, ArtifactLibrary.Content content) {
        if (threadId != null) {
            return Uni.createFrom().failure(new UnsupportedOperationException("Thread file delivery is unavailable"));
        }
        return send(providerId, chatId, content);
    }
}
