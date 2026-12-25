package dev.omatheusmesmo.qlawkus.messaging.session;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;

/** Opens or selects the platform thread that carries a new task session. */
public interface NativeThreadSessionSupport {

    record NewSessionPlace(SessionBinding binding, String replyChatId) {
    }

    /**
     * Where {@code /new} should bind when the channel uses native threads. Empty when the command
     * should use the message's chat place as today.
     */
    Optional<NewSessionPlace> placeForNew(MessagingMessage message, String title);

    /** Context for the model when {@code threadId} is a task session thread, not a crew thread. */
    Optional<String> boundTaskContext(String threadId);
}
