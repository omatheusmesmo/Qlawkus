package dev.omatheusmesmo.qlawkus.card;

/** What a card is about. The kind does not decide the look; the {@link CardState} does. */
public enum CardKind {
    APPROVAL,
    CREW,
    HEARTBEAT,
    TASK_FAILURE,
    NOTICE,
    QUESTION
}
