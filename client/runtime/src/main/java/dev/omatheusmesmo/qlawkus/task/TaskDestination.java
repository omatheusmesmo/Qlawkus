package dev.omatheusmesmo.qlawkus.task;

/**
 * Where a scheduled reply goes: a chat of a provider and, when the task was scheduled from one, the thread of that
 * chat. {@code chatId} stays the parent chat, which the owner's chats and the failure notices key on; the reply
 * goes to {@code threadId} when there is one.
 */
public record TaskDestination(String providerId, String chatId, String threadId) {

    /** Stands in for the destination of a stored record that has none, which therefore never runs. */
    public static final TaskDestination NONE = new TaskDestination("none", "none", null);

    /**
     * The conversation that scheduled the task, for an owner who talks through REST or the console and has no
     * messaging chat yet: the task runs, and its reply stays in that conversation.
     */
    public static final TaskDestination CONVERSATION = new TaskDestination("conversation", "conversation", null);

    public TaskDestination {
        DynamicTaskScheduler.requireText(providerId, "providerId", DynamicTaskScheduler.MAX_DESTINATION_LENGTH);
        DynamicTaskScheduler.requireText(chatId, "chatId", DynamicTaskScheduler.MAX_DESTINATION_LENGTH);
        if (threadId != null) {
            DynamicTaskScheduler.requireText(threadId, "threadId", DynamicTaskScheduler.MAX_DESTINATION_LENGTH);
        }
    }

    public TaskDestination(String providerId, String chatId) {
        this(providerId, chatId, null);
    }
}
