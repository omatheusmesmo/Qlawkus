package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.time.Instant;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.Logged;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import io.quarkus.logging.Log;

@QlawTool
@ApplicationScoped
@Logged
public class GoogleAuthTool {

    private final GoogleAuthorizationUrls authorizationUrls;
    private final CredentialVaultService vault;
    private final Instance<GoogleAuthDeliveryContext> deliveryContextInstance;

    private volatile String lastAuthorizationStatus;
    private volatile Instant lastAuthorizationAt;

    @Inject
    public GoogleAuthTool(GoogleAuthorizationUrls authorizationUrls, CredentialVaultService vault,
            Instance<GoogleAuthDeliveryContext> deliveryContextInstance) {
        this.authorizationUrls = authorizationUrls;
        this.vault = vault;
        this.deliveryContextInstance = deliveryContextInstance;
    }

    private String persistedNote(boolean hasRefreshToken) {
        if (!hasRefreshToken || vault.persistent()) {
            return String.valueOf(hasRefreshToken);
        }
        return "false, kept in memory only and lost at the next restart. To keep it: " + vault.howToPersist();
    }

    void onRefreshTokenCaptured(@ObservesAsync RefreshTokenCapturedEvent event) {
        lastAuthorizationStatus = "authorized";
        lastAuthorizationAt = Instant.now();
        Log.info("GoogleAuthTool: authorization confirmed via callback");
    }

    @Tool("Check if Google authorization is currently active. Returns the authorization status "
            + "and when it was last confirmed. Use this after the user says they authorized to verify "
            + "the callback was received before retrying any Google API calls.")
    public String checkGoogleAuthorization() {
        if (vault.reauthorizationRequired()) {
            return "Google authorization status: reauthorization_required (refresh token expired or revoked). "
                    + "Call startGoogleAuthorization to authorize again. " + GoogleAuthorizationUrls.NEVER_REPEAT;
        }
        String token = vault.getAccessToken();
        if (vault.reauthorizationRequired()) {
            return "Google authorization status: reauthorization_required (refresh token expired or revoked). "
                    + "Call startGoogleAuthorization to authorize again. " + GoogleAuthorizationUrls.NEVER_REPEAT;
        }
        boolean hasToken = token != null && !token.isBlank();
        String refreshToken = vault.getDecryptedRefreshToken();
        boolean hasRefreshToken = refreshToken != null && !refreshToken.isBlank();

        if (lastAuthorizationStatus != null) {
            return String.format(
                    "Google authorization status: %s (confirmed at %s). Access token available: %s. Refresh token persisted: %s.",
                    lastAuthorizationStatus, lastAuthorizationAt, hasToken, persistedNote(hasRefreshToken));
        }

        if (hasRefreshToken) {
            return String.format(
                    "Google authorization status: previously authorized (refresh token exists). Access token available: %s.",
                    hasToken);
        }

        return "Google authorization status: not_authorized. No refresh token found. "
                + "Call startGoogleAuthorization to begin the authorization flow. " + GoogleAuthorizationUrls.NEVER_REPEAT;
    }

    @ToolAccess(AccessClass.CREATE)
    @Tool("""
            Builds a Google OAuth authorization URL the user must visit to grant the app access to their \
            Google account. Use it when the user asks for something in Google Calendar, Gmail, Drive, Sheets \
            or Cloud Storage and you have no tool for it (those tools are offered from the next message after \
            an account is connected), or when a Google call returns 401, 403 or invalid_grant. \
            \
            IMPORTANT: This tool returns a multi-line message containing the authorization URL. You MUST \
            relay that exact message back to the user verbatim - do not summarize, paraphrase, or omit \
            the URL. A link works once and for ten minutes: call this tool every time, never repeat a link \
            from earlier in the conversation. After the user clicks the URL and authorizes, use checkGoogleAuthorization to verify \
            the callback was received before retrying the original API call. \
            \
            On internal configuration errors (e.g. missing client id), this tool returns a diagnostic \
            message instead of throwing. Forward that diagnostic verbatim to the user.""")
    public String startGoogleAuthorization() {
        if (!authorizationUrls.clientConfigured()) {
            return "Google OAuth client is not configured. The operator needs to set GOOGLE_CLIENT_ID and "
                    + "GOOGLE_CLIENT_SECRET environment variables.";
        }

        String memoryId = null;
        String providerId = null;
        String chatId = null;
        if (!deliveryContextInstance.isUnsatisfied()) {
            GoogleAuthDeliveryContext ctx = deliveryContextInstance.get();
            if (ctx.unattended()) {
                return GoogleAuthorizationUrls.NO_LINK_UNATTENDED;
            }
            memoryId = ctx.memoryId();
            providerId = ctx.providerId();
            chatId = ctx.chatId();
        }

        String url = authorizationUrls.issue(memoryId, providerId, chatId);

        return String.format(
                "To authorize me to access your Google account, please open this URL in your browser:\n\n"
                        + "%s\n\n"
                        + GoogleAuthorizationUrls.LINK_LIFETIME + " "
                        + "After signing in and approving the requested permissions, Google will redirect "
                        + "you back automatically. You'll see a confirmation page when it's done. "
                        + "If the page does not load (for example because you are not on the machine running me), "
                        + "copy the address your browser ended on and paste it here in this chat, or into the Google "
                        + "step of the console. "
                        + "Then use checkGoogleAuthorization to verify the callback was received "
                        + "before retrying your request.",
                url);
    }
}
