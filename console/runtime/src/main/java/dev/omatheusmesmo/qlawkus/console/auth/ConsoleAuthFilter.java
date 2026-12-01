package dev.omatheusmesmo.qlawkus.console.auth;

import dev.omatheusmesmo.qlawkus.console.ConsoleConfig;
import dev.omatheusmesmo.qlawkus.console.onboarding.FirstRunRedirect;
import dev.omatheusmesmo.qlawkus.security.AdminSetupService;
import io.quarkus.logging.Log;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.vertx.http.runtime.security.BasicAuthenticationMechanism;
import io.quarkus.vertx.http.runtime.security.HttpAuthenticationMechanism;
import io.vertx.core.http.Cookie;
import io.vertx.core.http.CookieSameSite;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * Coordinates pre-auth and post-auth HTTP behavior for console form authentication:
 * <ul>
 *     <li>Redirects console page visits to {@code /console/first-run} before auth when setup is open.</li>
 *     <li>Refuses invalidated or expired session cookies and clears them before Quarkus restores them.</li>
 *     <li>Enforces per-IP rate limiting on failed logins and logs failures without credentials.</li>
 *     <li>Keeps unauthenticated {@code /api/*} requests answering {@code 401} rather than redirecting to HTML login.</li>
 * </ul>
 */
@ApplicationScoped
public class ConsoleAuthFilter {

    private static final int PRE_AUTH_ORDER = -300;
    private static final int POST_AUTH_ORDER = -190;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int SEE_OTHER = 303;
    private static final String FIRST_RUN_PATH = "/console/first-run";
    private static final String DEFAULT_COOKIE_NAME = "quarkus-credential";
    private static final String DEFAULT_COOKIE_PATH = "/";
    private static final String DEFAULT_POST_LOCATION = "/console/login";
    private static final String DEFAULT_REALM = "Qlawkus";
    private static final String RATE_LIMIT_MESSAGE =
            "Too many failed sign-in attempts. Wait and try again.";

    private final ConsoleSessionStore sessionStore;
    private final LoginRateLimiter rateLimiter;
    private final ConsoleConfig consoleConfig;
    private final Instance<AdminSetupService> setup;
    private final Template loginPage;
    private final String cookieName;
    private final String cookiePath;
    private final String postLocation;
    private final HttpAuthenticationMechanism apiBasicChallenge;

    @Inject
    public ConsoleAuthFilter(ConsoleSessionStore sessionStore,
                             LoginRateLimiter rateLimiter,
                             ConsoleConfig consoleConfig,
                             Instance<AdminSetupService> setup,
                             @Location("console/login.html") Template loginPage) {
        this.sessionStore = sessionStore;
        this.rateLimiter = rateLimiter;
        this.consoleConfig = consoleConfig;
        this.setup = setup;
        this.loginPage = loginPage;
        Config config = ConfigProvider.getConfig();
        this.cookieName = config.getOptionalValue("quarkus.http.auth.form.cookie-name", String.class)
                .orElse(DEFAULT_COOKIE_NAME);
        this.cookiePath = config.getOptionalValue("quarkus.http.auth.form.cookie-path", String.class)
                .orElse(DEFAULT_COOKIE_PATH);
        this.postLocation = normalizeLocation(
                config.getOptionalValue("quarkus.http.auth.form.post-location", String.class)
                        .orElse(DEFAULT_POST_LOCATION));
        String realm = config.getOptionalValue("quarkus.http.auth.realm", String.class)
                .orElse(DEFAULT_REALM);
        this.apiBasicChallenge = new BasicAuthenticationMechanism(realm, false, BasicAuthenticationMechanism.PRIORITY);
    }

    void register(@Observes Router router) {
        router.route().order(PRE_AUTH_ORDER).handler(this::beforeAuthentication);
        router.route().order(POST_AUTH_ORDER).handler(this::wrapApiChallenge);
    }

    private void beforeAuthentication(RoutingContext ctx) {
        HttpServerRequest request = ctx.request();
        String path = ctx.normalizedPath();

        if (HttpMethod.GET.equals(request.method())
                && FirstRunRedirect.isConsolePage(path)
                && setupOpen()) {
            ctx.response()
                    .setStatusCode(SEE_OTHER)
                    .putHeader(HttpHeaders.LOCATION, FIRST_RUN_PATH)
                    .end();
            return;
        }

        String incomingCookie = readCookie(request);
        Duration maxLifetime = consoleConfig.session().maxLifetime();
        if (incomingCookie != null && sessionStore.isInvalidated(incomingCookie, maxLifetime)) {
            clearSessionCookie(ctx);
            incomingCookie = null;
        }

        if (HttpMethod.POST.equals(request.method()) && postLocation.equals(path)) {
            handleLoginPost(ctx);
            return;
        }

        if (incomingCookie != null) {
            final String previous = incomingCookie;
            ctx.addBodyEndHandler(ignored -> {
                String rotated = extractIssuedCookie(ctx.response().headers().getAll(HttpHeaders.SET_COOKIE));
                if (rotated != null && !rotated.equals(previous)) {
                    sessionStore.rotateSession(previous, rotated);
                }
            });
        }

        ctx.next();
    }

    private void handleLoginPost(RoutingContext ctx) {
        String clientIp = clientIp(ctx.request());
        if (rateLimiter.isBlocked(clientIp)) {
            long retryAfter = rateLimiter.retryAfterSeconds(clientIp);
            String body = loginPage.data("error", RATE_LIMIT_MESSAGE).render();
            ctx.response()
                    .setStatusCode(TOO_MANY_REQUESTS)
                    .putHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter))
                    .putHeader(HttpHeaders.CACHE_CONTROL, "no-store")
                    .putHeader(HttpHeaders.CONTENT_TYPE, "text/html; charset=UTF-8")
                    .end(body);
            return;
        }

        ctx.addBodyEndHandler(ignored -> {
            String issued = extractIssuedCookie(ctx.response().headers().getAll(HttpHeaders.SET_COOKIE));
            if (issued != null) {
                rateLimiter.recordSuccess(clientIp);
                sessionStore.registerSession(issued);
            } else {
                rateLimiter.recordFailure(clientIp);
                Log.warn("Console login failed");
            }
        });
        ctx.next();
    }

    private void wrapApiChallenge(RoutingContext ctx) {
        String path = ctx.normalizedPath();
        if ((path.equals("/api") || path.startsWith("/api/"))
                && ctx.get(HttpAuthenticationMechanism.class.getName()) == null) {
            ctx.put(HttpAuthenticationMechanism.class.getName(), apiBasicChallenge);
        }
        ctx.next();
    }

    private boolean setupOpen() {
        return setup.isResolvable() && setup.get().required();
    }

    private String readCookie(HttpServerRequest request) {
        Cookie cookie = request.getCookie(cookieName);
        if (cookie == null) {
            return null;
        }
        String value = cookie.getValue();
        return value == null || value.isBlank() ? null : value;
    }

    private void clearSessionCookie(RoutingContext ctx) {
        Cookie cleared = Cookie.cookie(cookieName, "")
                .setMaxAge(0)
                .setPath(cookiePath)
                .setHttpOnly(true)
                .setSameSite(CookieSameSite.STRICT)
                .setSecure(ctx.request().isSSL());
        ctx.response().addCookie(cleared);
    }

    private String extractIssuedCookie(List<String> setCookieHeaders) {
        if (setCookieHeaders == null || setCookieHeaders.isEmpty()) {
            return null;
        }
        for (String header : setCookieHeaders) {
            int eq = header.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = header.substring(0, eq).trim();
            if (!cookieName.equals(name)) {
                continue;
            }
            int semi = header.indexOf(';', eq + 1);
            String value = (semi < 0 ? header.substring(eq + 1) : header.substring(eq + 1, semi)).trim();
            if (!value.isEmpty() && !header.contains("Max-Age=0")) {
                return value;
            }
        }
        return null;
    }

    private static String clientIp(HttpServerRequest request) {
        if (request.remoteAddress() == null) {
            return "unknown";
        }
        String host = request.remoteAddress().hostAddress();
        return host == null || host.isBlank() ? "unknown" : host;
    }

    private static String normalizeLocation(String location) {
        return location.startsWith("/") ? location : "/" + location;
    }
}
