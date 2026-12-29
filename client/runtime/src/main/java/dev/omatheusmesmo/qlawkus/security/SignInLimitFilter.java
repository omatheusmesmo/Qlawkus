package dev.omatheusmesmo.qlawkus.security;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;

/**
 * Applies {@link SignInLimiter} to HTTP Basic, before Quarkus authenticates the request, so a refused attempt costs no
 * password hash. A right password does not clear the count, unlike on the console form: a script that keeps signing in
 * from the same address, such as one behind the same proxy, would otherwise give a guessing attack a new start each time.
 */
@ApplicationScoped
public class SignInLimitFilter {

    private static final int BEFORE_AUTHENTICATION = -300;
    private static final int UNAUTHORIZED = 401;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final String BASIC = "Basic ";

    private final SignInLimiter limiter;

    @Inject
    public SignInLimitFilter(SignInLimiter limiter) {
        this.limiter = limiter;
    }

    void register(@Observes Router router) {
        router.route().order(BEFORE_AUTHENTICATION).handler(this::limit);
    }

    private void limit(RoutingContext context) {
        String authorization = context.request().getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.regionMatches(true, 0, BASIC, 0, BASIC.length())) {
            context.next();
            return;
        }
        String client = SignInLimiter.addressOf(context);
        if (limiter.isBlocked(client)) {
            context.response()
                    .setStatusCode(TOO_MANY_REQUESTS)
                    .putHeader(HttpHeaders.RETRY_AFTER, Long.toString(limiter.retryAfterSeconds(client)))
                    .putHeader(HttpHeaders.CACHE_CONTROL, "no-store")
                    .putHeader(HttpHeaders.CONTENT_TYPE, "application/json")
                    .end(new JsonObject().put("error", "Too many failed sign-in attempts. Wait and try again.").encode());
            return;
        }
        context.addHeadersEndHandler(ignored -> {
            if (context.response().getStatusCode() == UNAUTHORIZED) {
                limiter.recordFailure(client);
                Log.warn("HTTP Basic sign-in failed");
            }
        });
        context.next();
    }
}
