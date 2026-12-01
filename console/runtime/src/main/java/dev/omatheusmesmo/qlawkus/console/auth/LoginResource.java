package dev.omatheusmesmo.qlawkus.console.auth;

import dev.omatheusmesmo.qlawkus.security.AdminSetupService;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.vertx.http.runtime.security.FormAuthenticationMechanism;
import io.vertx.core.http.Cookie;
import io.vertx.ext.web.RoutingContext;
import jakarta.annotation.security.PermitAll;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Serves the console login page ({@code GET /console/login}) and handles sign-out
 * ({@code POST /console/logout}), revoking the session cookie server-side before clearing it.
 */
@Path("/console")
@PermitAll
public class LoginResource {

    private static final String LOGIN_ERROR =
            "Sign in failed. Check your username and password and try again.";
    private static final String DEFAULT_COOKIE_NAME = "quarkus-credential";

    private final Template loginPage;
    private final ConsoleSessionStore sessionStore;
    private final Instance<AdminSetupService> setup;
    private final SecurityIdentity identity;
    private final String cookieName;

    @Inject
    public LoginResource(@Location("console/login.html") Template loginPage,
                         ConsoleSessionStore sessionStore,
                         Instance<AdminSetupService> setup,
                         SecurityIdentity identity) {
        this.loginPage = loginPage;
        this.sessionStore = sessionStore;
        this.setup = setup;
        this.identity = identity;
        this.cookieName = ConfigProvider.getConfig()
                .getOptionalValue("quarkus.http.auth.form.cookie-name", String.class)
                .orElse(DEFAULT_COOKIE_NAME);
    }

    @GET
    @Path("/login")
    @Produces(MediaType.TEXT_HTML)
    public Response login(@QueryParam("error") String error) {
        if (setup.isResolvable() && setup.get().required()) {
            return Response.seeOther(URI.create("/console/first-run"))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .build();
        }
        if (identity != null && !identity.isAnonymous()) {
            return Response.seeOther(URI.create("/console"))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .build();
        }
        String errorMessage = error != null && !error.isBlank() ? LOGIN_ERROR : null;
        return Response.ok(loginPage.data("error", errorMessage))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }

    @POST
    @Path("/logout")
    @Produces(MediaType.TEXT_HTML)
    public Response logout(@Context RoutingContext routingContext) {
        if (routingContext != null) {
            Cookie cookie = routingContext.request().getCookie(cookieName);
            if (cookie != null && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                sessionStore.revoke(cookie.getValue());
            }
            FormAuthenticationMechanism.logout(routingContext);
        }
        return Response.seeOther(URI.create("/console/login"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }
}
