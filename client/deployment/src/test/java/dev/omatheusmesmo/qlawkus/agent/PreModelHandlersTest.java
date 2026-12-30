package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PreModelHandlersTest {

    private static final String PLANTED = "planted-secret-code-4/0AXYZ";

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot("conversation-1", "telegram",
            "42");

    private static final AgentDeliveryContext DELIVERY = new AgentDeliveryContext();

    @AfterEach
    void clearTheDeliveryContext() {
        DELIVERY.clear();
    }

    private static PreModelHandlers handlersOf(PreModelHandler... handlers) {
        @SuppressWarnings("unchecked")
        Instance<PreModelHandler> instance = mock(Instance.class);
        when(instance.iterator()).thenAnswer(call -> List.of(handlers).iterator());
        return new PreModelHandlers(instance, DELIVERY);
    }

    private static PreModelHandler claiming(String prefix, String reply) {
        return new PreModelHandler() {
            @Override
            public boolean claims(String text) {
                return text != null && text.startsWith(prefix);
            }

            @Override
            public String handle(String text) {
                return reply;
            }
        };
    }

    @Test
    void aMessageNoHandlerClaimsStaysForTheModel() {
        PreModelHandlers handlers = handlersOf(claiming("callback:", "done"));

        assertFalse(handlers.claims("what is the weather"));
        assertFalse(handlers.claims(null));
    }

    @Test
    void theFirstHandlerThatClaimsAMessageAnswersIt() {
        PreModelHandlers handlers = handlersOf(claiming("a:", "first"), claiming("a:", "second"));

        assertTrue(handlers.claims("a: hello"));
        assertEquals("first", handlers.handle("a: hello", ORIGIN));
    }

    @Test
    void aHandlerThatFailsStillAnswersWithoutSendingTheMessageToTheModelAndWithoutEchoingIt() {
        PreModelHandler failing = new PreModelHandler() {
            @Override
            public boolean claims(String text) {
                return true;
            }

            @Override
            public String handle(String text) {
                throw new IllegalStateException("boom while handling " + text);
            }
        };
        PreModelHandlers handlers = handlersOf(failing);

        String reply = handlers.handle("callback: " + PLANTED, ORIGIN);

        assertFalse(reply.contains(PLANTED), reply);
        assertTrue(reply.contains("not sent to the model"), reply);
        assertNull(DELIVERY.memoryId());
    }

    @Test
    void theHandlerKnowsWhichChatTheMessageCameFromAndTheThreadForgetsItAfterwards() {
        AtomicReference<AgentDeliveryContext.Snapshot> seen = new AtomicReference<>();
        PreModelHandlers handlers = handlersOf(new PreModelHandler() {
            @Override
            public boolean claims(String text) {
                return true;
            }

            @Override
            public String handle(String text) {
                seen.set(DELIVERY.snapshot());
                return "done";
            }
        });

        handlers.handle("callback: x", ORIGIN);

        assertEquals(ORIGIN, seen.get());
        assertNull(DELIVERY.memoryId());
        assertFalse(DELIVERY.hasDeliveryInfo());
    }

    @Test
    void aMessageNobodyClaimsIsNotHandled() {
        PreModelHandlers handlers = handlersOf();

        assertFalse(handlers.claims("anything"));
        Iterator<PreModelHandler> none = List.<PreModelHandler> of().iterator();
        assertFalse(none.hasNext());
    }
}
