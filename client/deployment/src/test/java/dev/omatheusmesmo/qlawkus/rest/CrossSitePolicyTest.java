package dev.omatheusmesmo.qlawkus.rest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CrossSitePolicyTest {

    private static final String HOST = "qlawkus.example:8742";

    @Test
    void guardsOnlyStateChangingCallsOnTheOwnerSurface() {
        assertTrue(CrossSitePolicy.guards("POST", "/api/admin/approvals/x/approve"));
        assertTrue(CrossSitePolicy.guards("delete", "/console/memory/1"));
        assertTrue(CrossSitePolicy.guards("PUT", "/api/chat/sync"));
        assertFalse(CrossSitePolicy.guards("GET", "/api/admin/approvals"));
        assertFalse(CrossSitePolicy.guards("POST", "/api/webhook/telegram"));
        assertFalse(CrossSitePolicy.guards("POST", "/api/administrator"));
        assertFalse(CrossSitePolicy.guards("POST", "/consoleX"));
    }

    @Test
    void noHeadersIsAScriptAndPasses() {
        assertTrue(CrossSitePolicy.allowed(null, null, HOST));
    }

    @Test
    void sameOriginMetadataPasses() {
        assertTrue(CrossSitePolicy.allowed("same-origin", "https://qlawkus.example:8742", HOST));
        assertTrue(CrossSitePolicy.allowed("same-origin", null, HOST));
        assertTrue(CrossSitePolicy.allowed(null, "HTTPS://QLAWKUS.EXAMPLE:8742", HOST));
    }

    @Test
    void anyOtherFetchSiteIsRefused() {
        assertFalse(CrossSitePolicy.allowed("cross-site", null, HOST));
        assertFalse(CrossSitePolicy.allowed("same-site", null, HOST));
        assertFalse(CrossSitePolicy.allowed("none", null, HOST));
        assertFalse(CrossSitePolicy.allowed("cross-site", "https://qlawkus.example:8742", HOST));
    }

    @Test
    void anOriginThatIsNotTheRequestsOwnIsRefused() {
        assertFalse(CrossSitePolicy.allowed(null, "https://evil.example", HOST));
        assertFalse(CrossSitePolicy.allowed(null, "https://qlawkus.example", HOST));
        assertFalse(CrossSitePolicy.allowed(null, "https://qlawkus.example:8742.evil.example", HOST));
        assertFalse(CrossSitePolicy.allowed(null, "null", HOST));
        assertFalse(CrossSitePolicy.allowed(null, "", HOST));
        assertFalse(CrossSitePolicy.allowed(null, "file://qlawkus.example:8742", HOST));
        assertFalse(CrossSitePolicy.allowed(null, "https://qlawkus.example:8742", null));
        assertFalse(CrossSitePolicy.allowed(null, "ht tp://bad", HOST));
    }
}
