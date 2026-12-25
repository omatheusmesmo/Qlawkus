package dev.omatheusmesmo.qlawkus.tools.google.auth;

import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import io.quarkus.security.Authenticated;

/**
 * The console's way to finish an authorization from a browser that cannot reach this instance: the owner
 * pastes the address the browser ended on after Google's consent screen and this completes it. It is the
 * form-driven counterpart of {@link GoogleOAuthCallbackResource}, with the same validation, because both
 * go through {@link GoogleAuthorizationService}.
 *
 * <p>
 * Answers the way console actions do: {@code 204} on success, otherwise a JSON {@code error} message
 * and the {@code field} to mark. The address travels in the POST body, never in a URL, and neither the
 * message nor any log line carries the authorization code. {@code @Authenticated}: it binds a Google
 * account to the agent, so it is an owner action.
 */
@Path("/api/google/oauth/paste")
@Authenticated
public class GoogleOAuthPasteResource {

    private static final String FIELD = "url";

    private final GoogleAuthorizationUrls urls;
    private final GoogleAuthorizationService authorization;

    @Inject
    public GoogleOAuthPasteResource(GoogleAuthorizationUrls urls, GoogleAuthorizationService authorization) {
        this.urls = urls;
        this.authorization = authorization;
    }

    @POST
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    @Produces(MediaType.APPLICATION_JSON)
    public Response paste(@FormParam(FIELD) String url) {
        if (!urls.clientConfigured()) {
            return failure(Response.Status.CONFLICT.getStatusCode(),
                    "This agent has no Google OAuth client yet. Set GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET, "
                            + "restart, then authorize again.");
        }
        if (url == null || url.isBlank()) {
            return failure(Response.Status.BAD_REQUEST.getStatusCode(),
                    "Paste the address your browser ended on.");
        }
        GoogleAuthorizationService.Outcome outcome = authorization.completeFromAddress(url, "console");
        if (outcome.authorized()) {
            return Response.noContent().build();
        }
        return failure(outcome.status().httpStatus(), outcome.message());
    }

    private Response failure(int status, String message) {
        return Response.status(status).type(MediaType.APPLICATION_JSON)
                .entity(Map.of("error", message, "field", FIELD)).build();
    }
}
