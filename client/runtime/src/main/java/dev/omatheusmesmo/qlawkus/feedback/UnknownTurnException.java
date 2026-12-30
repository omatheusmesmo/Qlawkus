package dev.omatheusmesmo.qlawkus.feedback;

/** The owner marked a turn whose reply the conversation does not hold, or no longer does. */
public class UnknownTurnException extends IllegalArgumentException {

    public UnknownTurnException(String turnId) {
        super("There is no stored reply of turn " + turnId);
    }
}
