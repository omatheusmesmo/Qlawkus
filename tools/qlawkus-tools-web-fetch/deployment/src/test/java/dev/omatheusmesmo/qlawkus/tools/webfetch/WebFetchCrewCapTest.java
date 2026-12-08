package dev.omatheusmesmo.qlawkus.tools.webfetch;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.ToolResultCap;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(WebFetchCrewCapTest.Profile.class)
class WebFetchCrewCapTest {

    private static HttpServer server;
    private static String base;

    @Inject
    @QlawTool
    WebFetchTool tool;

    @Inject
    AgentDeliveryContext delivery;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/big", exchange -> {
            byte[] big = new byte[50_000];
            Arrays.fill(big, (byte) 'z');
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, big.length);
            exchange.getResponseBody().write(big);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @AfterEach
    void clear() {
        delivery.clear();
    }

    @Test
    void cdiInjectedToolAppliesCrewResultCapOverrideOnlyInsideCrewTurns() {
        delivery.set("telegram:42", "telegram", "42");
        String ownerOutput = tool.fetchUrl(base + "/big", null);
        assertTrue(ownerOutput.length() > 1100 && ownerOutput.length() <= 4000,
                "owner length=" + ownerOutput.length());

        delivery.set(ConversationId.crew("0123456789abcdef", "research"), "telegram", "42", true);
        String crewOutput = tool.fetchUrl(base + "/big", null);
        assertTrue(crewOutput.length() <= 1100, "crew length=" + crewOutput.length());
        assertTrue(crewOutput.contains("cut, "), crewOutput);
        assertTrue(crewOutput.contains("characters left"), crewOutput);
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(CrewOverrideCap.class);
        }
    }

    @Alternative
    @ApplicationScoped
    public static class CrewOverrideCap implements ToolResultCap {

        private final AgentDeliveryContext delivery;

        @Inject
        public CrewOverrideCap(AgentDeliveryContext delivery) {
            this.delivery = delivery;
        }

        @Override
        public int cap(int toolMaxChars) {
            if (ConversationId.isCrew(delivery.snapshot().memoryId())) {
                return Math.min(toolMaxChars, 1100);
            }
            return toolMaxChars;
        }
    }
}
