package dev.omatheusmesmo.qlawkus.cognition.gate;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.data.message.ChatMessage;
import io.quarkus.arc.DefaultBean;

/**
 * The default {@link TurnGate}: every turn is worth its generation, so the seam changes nothing until
 * a distribution supplies a real gate.
 */
@DefaultBean
@ApplicationScoped
public class PassThroughTurnGate implements TurnGate {

    @Override
    public boolean worthIt(TurnQuestion question, List<ChatMessage> messages) {
        return true;
    }
}
