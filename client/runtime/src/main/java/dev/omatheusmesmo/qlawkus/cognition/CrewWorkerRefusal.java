package dev.omatheusmesmo.qlawkus.cognition;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;

/**
 * The cognition tools are not {@code @QlawTool} beans, so no approval gate stands in front of them. A crew
 * worker reads material the owner has not seen, so it is refused outright wherever one of them would change
 * what the agent knows or how it behaves.
 */
final class CrewWorkerRefusal {

  static final String MESSAGE = "Not run: a crew worker cannot change memory, the owner profile, the persona "
      + "or skills. Report what you would have saved in your result.";

  private CrewWorkerRefusal() {
  }

  static boolean applies(AgentDeliveryContext delivery) {
    return delivery != null && ConversationId.isCrew(delivery.memoryId());
  }
}
