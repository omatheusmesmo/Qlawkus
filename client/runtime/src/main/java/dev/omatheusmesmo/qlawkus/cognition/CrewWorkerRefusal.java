package dev.omatheusmesmo.qlawkus.cognition;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;

/**
 * The cognition tools are not {@code @QlawTool} beans, so no approval gate stands in front of them. A crew
 * worker reads material the owner has not seen, so it is refused outright wherever one of them would change
 * what the agent knows or how it behaves. Reading the owner's memory is refused too unless the turn that started
 * the crew shared that slice with the worker.
 */
final class CrewWorkerRefusal {

    static final String MESSAGE = "Not run: a crew worker cannot change memory, the owner profile, the persona "
            + "or skills. Report what you would have saved in your result.";

    private CrewWorkerRefusal() {
    }

    /**
     * The answer a memory tool gives a worker that was not given {@code slice}. It tells the worker to go on
     * without it rather than retry, since no other call would get it.
     */
    static String notShared(MemorySlice slice) {
        return "Not run: the owner's " + slice.word() + " were not shared with this crew worker. Do the task from "
                + "your brief and say in your result what you could not check.";
    }

    static boolean deniesMemory(AgentDeliveryContext delivery, WorkerMemoryPolicy policy, MemorySlice slice) {
        return applies(delivery) && !policy.allows(delivery.memoryId(), slice);
    }

    static boolean applies(AgentDeliveryContext delivery) {
        return delivery != null && ConversationId.isCrew(delivery.memoryId());
    }
}
