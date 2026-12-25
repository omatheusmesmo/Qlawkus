package dev.omatheusmesmo.qlawkus.it.console;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URL;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.Cookie;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import io.quarkiverse.playwright.InjectPlaywright;
import io.quarkiverse.playwright.WithPlaywright;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;

/**
 * A pending approval of the conversation appears in its chat page and is decided from there through the one
 * confirmation dialog, in a real Chromium, because the card arrives by an HTMX poll that has to leave the dialog alone.
 */
@QuarkusTest
@WithPlaywright
class ChatApprovalsBrowserTest {

    @InjectPlaywright
    BrowserContext context;

    @TestHTTPResource
    URL base;

    @Inject
    ApprovalService approvals;

    private Page page;

    @BeforeEach
    void signIn() {
        String cookie = ConsoleAuth.login("qlawkus", "qlawkus-test");
        context.addCookies(List.of(new Cookie("quarkus-credential", cookie)
                .setDomain(base.getHost()).setPath("/")));
        page = context.newPage();
    }

    private String raise(String sessionId, String argument) {
        approvals.requestApproval("sendEmail", "{\"to\":\"" + argument + "\"}", sessionId,
                new AgentDeliveryContext.Snapshot(null, null, null));
        return approvals.list().stream().filter(request -> request.preview().contains(argument)).findFirst()
                .map(ApprovalRequest::id).orElseThrow();
    }

    @Test
    void aRequestRaisedWhileThePageIsOpenAppearsAndIsDeniedThroughTheDialog() {
        page.navigate(base + "console/chat");
        String sessionId = page.locator("#chat-form").getAttribute("data-session-id");

        String id = raise(sessionId, "browser-owner@example.com");
        Locator mine = page.locator("#chat-approval-" + id);

        assertThat(mine).hasCount(1);
        assertThat(mine.locator(".msg-card[data-card-kind=approval]")).hasCount(1);
        assertThat(mine).containsText("Request " + id);

        mine.locator("button:text-is('Deny')").click();
        assertThat(mine).hasCount(0);
        assertEquals(ApprovalStatus.DENIED, approvals.find(id).orElseThrow().status());
    }

    @Test
    void thePollLeavesAnOpenConfirmationDialogAlone() {
        page.navigate(base + "console/chat");
        String sessionId = page.locator("#chat-form").getAttribute("data-session-id");
        String id = raise(sessionId, "dialog-owner@example.com");
        Locator mine = page.locator("#chat-approval-" + id);
        assertThat(mine).hasCount(1);

        page.evaluate("id => window.__approve = document.querySelector('#chat-approval-' + id + ' button.btn-primary')", id);
        mine.locator("button:text-is('Approve')").click();
        assertThat(page.locator("#qk-confirm")).isVisible();
        page.waitForTimeout(4500);
        assertThat(page.locator("#qk-confirm")).isVisible();
        assertEquals(Boolean.TRUE, page.evaluate("document.contains(window.__approve)"));

        page.click("#qk-confirm-ok");
        assertThat(mine).hasCount(0);
        ApprovalStatus status = approvals.find(id).orElseThrow().status();
        assertEquals(false, status == ApprovalStatus.PENDING);
    }
}
