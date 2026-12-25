package dev.omatheusmesmo.qlawkus.tools.google.auth;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/**
 * Where Google sends the browser after consent, when the browser can reach this instance. It is open
 * because Google is the caller, and guarded by the single-use state {@code /api/google/oauth/start} (or
 * the chat tool) issued; the work is {@link GoogleAuthorizationService}, shared with the paste-back paths.
 */
@Path("/api/google/oauth/callback")
@PermitAll
public class GoogleOAuthCallbackResource {

    private final GoogleAuthorizationService authorization;

    @Inject
    public GoogleOAuthCallbackResource(GoogleAuthorizationService authorization) {
        this.authorization = authorization;
    }

    @GET
    @Produces(MediaType.TEXT_HTML)
    public Response callback(
            @QueryParam("code") String code,
            @QueryParam("state") String state,
            @QueryParam("error") String error,
            @QueryParam("error_description") String errorDescription) {

        GoogleAuthorizationService.Outcome outcome = authorization.complete(code, state, error, errorDescription, "callback");
        String body = outcome.authorized()
                ? "You can close this tab and return to the chat. I'll retry your request automatically."
                : outcome.message();
        return Response.status(outcome.status().httpStatus())
                .entity(htmlPage(outcome.status().title(), body))
                .build();
    }

    private String htmlPage(String title, String body) {
        return """
                <!doctype html><html><head><meta charset="utf-8">
                <title>%s</title>
                <style>
                body{font-family:system-ui,sans-serif;max-width:520px;margin:80px auto;padding:0 24px;color:#222}
                h1{font-size:24px;margin-bottom:16px}
                p{line-height:1.5}
                .card{background:#f6f8fa;border:1px solid #d1d9e0;border-radius:8px;padding:24px}
                </style></head>
                <body><div class="card"><h1>%s</h1><p>%s</p></div></body></html>
                """.formatted(escape(title), escape(title), escape(body));
    }

    private String escape(String s) {
        if (s == null)
            return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
