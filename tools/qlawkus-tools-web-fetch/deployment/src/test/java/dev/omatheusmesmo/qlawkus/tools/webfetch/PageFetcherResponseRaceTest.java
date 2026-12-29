package dev.omatheusmesmo.qlawkus.tools.webfetch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.http.TransientHttpException;
import io.vertx.core.Context;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClientAgent;
import io.vertx.core.http.HttpClientRequest;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.HttpServer;

/**
 * A small page can arrive in full while the thread that asked for it is descheduled between sending the
 * request and attaching the response callback. The client here holds that thread until the response has
 * ended, so the unlucky schedule happens every time. An event loop thread is not held: it is the thread
 * that delivers the response, so nothing can end before it returns.
 */
class PageFetcherResponseRaceTest {

    private final CountDownLatch ended = new CountDownLatch(1);
    private Vertx vertx;
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        vertx = Vertx.vertx();
        server = vertx.createHttpServer()
                .requestHandler(request -> request.response().putHeader("Content-Type", "text/plain").end("small"))
                .listen(0, "127.0.0.1").toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void stop() throws Exception {
        vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    @Test
    void aPageThatArrivesBeforeTheCallerResumesIsStillRead() {
        PageFetcher fetcher = fetcher((client, method, args) -> holdUntilEnded((Future<?>) invoke(client, method, args)));

        PageFetcher.Page page = fetcher.fetch(page());

        assertEquals("small", new String(page.body(), StandardCharsets.UTF_8));
    }

    @Test
    void aRequestTheClientRefusesFailsAtOnceInsteadOfTimingOut() {
        PageFetcher fetcher = fetcher((client, method, args) -> {
            throw new IllegalStateException("Client is closed");
        });

        TransientHttpException failure = assertThrows(TransientHttpException.class, () -> fetcher.fetch(page()));

        assertTrue(failure.getMessage().contains("IllegalStateException"), failure.getMessage());
    }

    private URI page() {
        return URI.create("http://127.0.0.1:" + server.actualPort() + "/page");
    }

    private PageFetcher fetcher(Call onRequest) {
        Vertx intercepted = proxy(Vertx.class, vertx, "createHttpClient", (real, method, args) -> proxy(HttpClientAgent.class,
                (HttpClientAgent) invoke(real, method, args), "request", onRequest));
        FetchPolicy loopback = new FetchPolicy(List.of(), true) {
            @Override
            public InetAddress[] resolve(URI uri) {
                return new InetAddress[] { InetAddress.getLoopbackAddress() };
            }
        };
        return new PageFetcher(new PinnedConnectionTest.StubConfig(), loopback, intercepted,
                PinnedConnectionTest.gate(PinnedConnectionTest.ledger()));
    }

    @SuppressWarnings("unchecked")
    private Future<?> holdUntilEnded(Future<?> requested) {
        return proxy(Future.class, requested, "compose", (real, method, args) -> {
            var send = (Function<HttpClientRequest, Future<HttpClientResponse>>) args[0];
            Future<HttpClientResponse> answered = ((Future<HttpClientRequest>) real).compose(request -> send.apply(request)
                    .onSuccess(response -> response.endHandler(done -> ended.countDown())));
            if (!Context.isOnEventLoopThread()) {
                assertTrue(ended.await(5, TimeUnit.SECONDS), "the response must end while the caller is held");
            }
            return answered;
        });
    }

    private static <T> T proxy(Class<T> type, T target, String intercepted, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
                (self, method, args) -> method.getName().equals(intercepted)
                        ? call.invoke(target, method, args)
                        : invoke(target, method, args)));
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    @FunctionalInterface
    private interface Call {
        Object invoke(Object target, Method method, Object[] args) throws Throwable;
    }
}
