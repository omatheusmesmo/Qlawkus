package dev.omatheusmesmo.qlawkus.it.google;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.util.AnnotationLiteral;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolProviderResult;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.QlawToolProvider;
import dev.omatheusmesmo.qlawkus.tools.google.auth.RefreshTokenCapturedEvent;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(GoogleToolDiscoveryTest.NoAccountYet.class)
class GoogleToolDiscoveryTest {

    /** Its own application, so that no other test has connected an account before. */
    public static class NoAccountYet implements QuarkusTestProfile {
    }

    @Inject
    Event<RefreshTokenCapturedEvent> refreshTokens;

    @Inject
    QlawToolProvider clawToolProvider;

    @Test
    void googleTools_areDiscoveredAsQlawToolBeans() {
        Instance<Object> clawToolBeans = Arc.container().select(Object.class, new QlawToolLiteral());

        Set<String> toolClassNames = clawToolBeans.stream()
                .map(proxy -> ClientProxy.unwrap(proxy).getClass().getName())
                .collect(Collectors.toSet());

        Set<String> simpleNames = toolClassNames.stream()
                .map(name -> name.replace("_Subclass", ""))
                .collect(Collectors.toSet());

        assertTrue(simpleNames.contains("dev.omatheusmesmo.qlawkus.tools.google.calendar.CalendarTool"),
                "CalendarTool should be discovered via @QlawTool. Got: " + toolClassNames);
        assertTrue(simpleNames.contains("dev.omatheusmesmo.qlawkus.tools.google.gmail.GmailTool"),
                "GmailTool should be discovered via @QlawTool. Got: " + toolClassNames);
        assertTrue(simpleNames.contains("dev.omatheusmesmo.qlawkus.tools.google.drive.DriveTool"),
                "DriveTool should be discovered via @QlawTool. Got: " + toolClassNames);
        assertTrue(simpleNames.contains("dev.omatheusmesmo.qlawkus.tools.google.sheets.SheetsTool"),
                "SheetsTool should be discovered via @QlawTool. Got: " + toolClassNames);
        assertTrue(simpleNames.contains("dev.omatheusmesmo.qlawkus.tools.google.storage.StorageTool"),
                "StorageTool should be discovered via @QlawTool. Got: " + toolClassNames);
    }

    @Test
    void clawToolProvider_providesGoogleToolSpecsOnceAnAccountIsConnected() {
        Set<String> before = clawToolProvider.provideTools(null).tools().keySet().stream()
                .map(ToolSpecification::name)
                .collect(Collectors.toSet());
        assertTrue(before.contains("startGoogleAuthorization"), "the way to connect stays. Got: " + before);
        for (String tool : List.of("listEvents", "sendEmail", "uploadFile", "readSheet", "listBuckets")) {
            assertFalse(before.contains(tool), tool + " cannot work without an account. Got: " + before);
        }

        refreshTokens.fireAsync(new RefreshTokenCapturedEvent("test-refresh-token", "openid"))
                .toCompletableFuture().join();
        ToolProviderResult result = clawToolProvider.provideTools(null);

        assertNotNull(result, "QlawToolProvider should return a non-null result");
        assertFalse(result.tools().isEmpty(), "QlawToolProvider should provide tool specs");

        Set<String> toolNames = result.tools().keySet().stream()
                .map(ToolSpecification::name)
                .collect(Collectors.toSet());

        assertTrue(toolNames.contains("listEvents"), "Should provide listEvents tool. Got: " + toolNames);
        assertTrue(toolNames.contains("createEvent"), "Should provide createEvent tool. Got: " + toolNames);
        assertTrue(toolNames.contains("checkAvailability"), "Should provide checkAvailability tool. Got: " + toolNames);
        assertTrue(toolNames.contains("suggestFocusTime"), "Should provide suggestFocusTime tool. Got: " + toolNames);
        assertTrue(toolNames.contains("listEmails"), "Should provide listEmails tool. Got: " + toolNames);
        assertTrue(toolNames.contains("sendEmail"), "Should provide sendEmail tool. Got: " + toolNames);
        assertTrue(toolNames.contains("searchEmails"), "Should provide searchEmails tool. Got: " + toolNames);
        assertTrue(toolNames.contains("getEmail"), "Should provide getEmail tool. Got: " + toolNames);
        assertTrue(toolNames.contains("replyToEmail"), "Should provide replyToEmail tool. Got: " + toolNames);
        assertTrue(toolNames.contains("trashEmail"), "Should provide trashEmail tool. Got: " + toolNames);
        assertTrue(toolNames.contains("untrashEmail"), "Should provide untrashEmail tool. Got: " + toolNames);
        assertTrue(toolNames.contains("modifyEmailLabels"), "Should provide modifyEmailLabels tool. Got: " + toolNames);
        assertTrue(toolNames.contains("listDriveFiles"), "Should provide listDriveFiles tool. Got: " + toolNames);
        assertTrue(toolNames.contains("uploadFile"), "Should provide uploadFile tool. Got: " + toolNames);
        assertTrue(toolNames.contains("downloadFile"), "Should provide downloadFile tool. Got: " + toolNames);
        assertTrue(toolNames.contains("shareFile"), "Should provide shareFile tool. Got: " + toolNames);
        assertTrue(toolNames.contains("trashFile"), "Should provide trashFile tool. Got: " + toolNames);
        assertTrue(toolNames.contains("untrashFile"), "Should provide untrashFile tool. Got: " + toolNames);
        assertTrue(toolNames.contains("readSheet"), "Should provide readSheet tool. Got: " + toolNames);
        assertTrue(toolNames.contains("writeSheet"), "Should provide writeSheet tool. Got: " + toolNames);
        assertTrue(toolNames.contains("updateCell"), "Should provide updateCell tool. Got: " + toolNames);
        assertTrue(toolNames.contains("listBuckets"), "Should provide listBuckets tool. Got: " + toolNames);
        assertTrue(toolNames.contains("uploadObject"), "Should provide uploadObject tool. Got: " + toolNames);
        assertTrue(toolNames.contains("downloadObject"), "Should provide downloadObject tool. Got: " + toolNames);
    }

    @SuppressWarnings("serial")
    static class QlawToolLiteral extends AnnotationLiteral<QlawTool> implements QlawTool {
        @Override
        public boolean capturePayload() {
            return true;
        }
    }
}
