package dev.omatheusmesmo.qlawkus.task;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;

/** The message that starts the turn of a scheduled task. */
final class ScheduledTaskPrompt {

    private ScheduledTaskPrompt() {
    }

    static String render(String id, String task, ZonedDateTime now) {
        return ProgramMessage.SCHEDULED_TASK.opening() + id + ", it is " + now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                + "). "
                + "What the owner asked for: " + task + "\n"
                + "Do it now, using your tools if they help. Reply with the message to send the owner, "
                + "or with an empty reply if there is nothing to send.";
    }
}
