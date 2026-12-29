package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;

import dev.omatheusmesmo.qlawkus.tool.shell.CommandProxy;
import io.quarkus.logging.Log;
import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.file.FileSystemOptions;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientResponse;
import io.vertx.core.http.HttpHeaders;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.http.RequestOptions;
import io.vertx.core.net.HostAndPort;
import io.vertx.core.net.NetClient;
import io.vertx.core.net.NetClientOptions;
import io.vertx.core.net.NetSocket;
import io.vertx.core.net.SocketAddress;

/**
 * A forward proxy on the loopback interface that connects only to the hosts of {@link EgressHosts}. HTTPS
 * goes through as a tunnel, which is not opened: the proxy sees the host and never the content.
 *
 * <p>
 * It looks the name up itself, after the list allowed it, and connects to the address it checked. A listed name
 * that leads to the private network is refused, also when it answers differently the second time.
 *
 * <p>
 * It runs on a Vert.x instance of its own. On the one of the application, the address of every request a command
 * makes, with its query, would become a tag of the HTTP metrics and part of a trace.
 */
final class EgressProxy {

    private static final String LOOPBACK = "127.0.0.1";

    private static final int MOST_AT_ONCE = 128;

    private static final int CONNECT_TIMEOUT_MILLIS = 10_000;

    private static final int IDLE_MINUTES = 5;

    private static final int LONGEST_NAME = 253;

    private static final int WEB = 80;

    private static final int LOOKUPS_AT_ONCE = 8;

    private static final int REMEMBERED_REFUSALS = 256;

    private static final Set<String> BETWEEN_TWO_PEERS = Set.of("connection", "keep-alive", "proxy-authenticate",
            "proxy-authorization", "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade");

    private final AllowedHosts allowed;

    private final Resolver resolver;

    private final Predicate<InetAddress> refusedAddress;

    private final Function<String, Optional<String>> conversations;

    private final AtomicInteger open = new AtomicInteger();

    private final Set<String> warned = Collections.newSetFromMap(new LinkedHashMap<>() {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > REMEMBERED_REFUSALS;
        }
    });

    private Vertx vertx;

    private NetClient tunnels;

    private HttpClient requests;

    /** Says whether commands can reach a host. Asked for every connection, so a change of the list holds at once. */
    @FunctionalInterface
    interface AllowedHosts {
        boolean allows(String host, int port);
    }

    /** Finds the addresses of a name. */
    @FunctionalInterface
    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    EgressProxy(AllowedHosts allowed, Resolver resolver, Predicate<InetAddress> refusedAddress,
            Function<String, Optional<String>> conversations) {
        this.allowed = allowed;
        this.resolver = resolver;
        this.refusedAddress = refusedAddress;
        this.conversations = conversations;
    }

    /** Listens on a free port of the loopback interface and returns it. */
    int start() {
        vertx = Vertx.vertx(new VertxOptions().setEventLoopPoolSize(1).setWorkerPoolSize(LOOKUPS_AT_ONCE)
                .setFileSystemOptions(new FileSystemOptions().setFileCachingEnabled(false)
                        .setClassPathResolvingEnabled(false)));
        tunnels = vertx.createNetClient(new NetClientOptions().setConnectTimeout(CONNECT_TIMEOUT_MILLIS)
                .setIdleTimeout(IDLE_MINUTES).setIdleTimeoutUnit(TimeUnit.MINUTES));
        requests = vertx.createHttpClient(new HttpClientOptions().setConnectTimeout(CONNECT_TIMEOUT_MILLIS)
                .setIdleTimeout(IDLE_MINUTES).setIdleTimeoutUnit(TimeUnit.MINUTES).setKeepAlive(false));
        HttpServer server = vertx.createHttpServer(new HttpServerOptions().setHost(LOOPBACK).setPort(0)
                .setIdleTimeout(IDLE_MINUTES).setIdleTimeoutUnit(TimeUnit.MINUTES)).requestHandler(this::handle);
        return server.listen().toCompletionStage().toCompletableFuture().join().actualPort();
    }

    void close() {
        vertx.close();
    }

    private void handle(HttpServerRequest request) {
        request.pause();
        if (open.incrementAndGet() > MOST_AT_ONCE) {
            open.decrementAndGet();
            answer(request, 503, "Too many connections at once. Try again in a moment.");
            return;
        }
        boolean tunnel = HttpMethod.CONNECT.equals(request.method());
        target(request, tunnel).ifPresentOrElse(target -> connect(request, target, tunnel), () -> {
            open.decrementAndGet();
            answer(request, 400, "This is a proxy for the web requests of commands.");
        });
    }

    private void connect(HttpServerRequest request, Target target, boolean tunnel) {
        if (!allowed.allows(target.host(), target.port())) {
            open.decrementAndGet();
            refuse(request, target, "not on the list of hosts");
            return;
        }
        vertx.executeBlocking(() -> address(target.host()), false)
                .compose(address -> tunnel ? tunnel(request, target, address) : forward(request, target, address))
                .onComplete(done -> open.decrementAndGet())
                .onFailure(failure -> {
                    if (failure instanceof PrivateAddressException) {
                        refuse(request, target, "leads to a private address");
                    } else {
                        Log.debugf("Egress to %s:%d failed: %s", target.host(), target.port(), failure.getMessage());
                        answer(request, 502, "Could not reach " + target.host() + ".");
                    }
                });
    }

    /** The first address of the name, when every one of them may be reached. */
    private InetAddress address(String host) throws UnknownHostException {
        InetAddress[] addresses = resolver.resolve(EgressAllowlist.normalize(host));
        for (InetAddress address : addresses) {
            if (refusedAddress.test(address)) {
                throw new PrivateAddressException();
            }
        }
        return addresses[0];
    }

    /** Completes when both ends of the tunnel are closed. */
    private Future<Void> tunnel(HttpServerRequest request, Target target, InetAddress address) {
        return tunnels.connect(socketAddress(address, target.port())).compose(upstream -> {
            upstream.pause();
            return request.toNetSocket().onFailure(gone -> upstream.close())
                    .compose(client -> join(client, upstream));
        });
    }

    private static Future<Void> join(NetSocket client, NetSocket upstream) {
        return Future.join(client.pipeTo(upstream), upstream.pipeTo(client)).otherwiseEmpty().mapEmpty();
    }

    private Future<Void> forward(HttpServerRequest request, Target target, InetAddress address) {
        RequestOptions options = new RequestOptions().setMethod(request.method())
                .setServer(socketAddress(address, target.port())).setHost(target.host()).setPort(target.port())
                .setURI(target.path());
        request.headers().forEach((name, value) -> {
            if (!BETWEEN_TWO_PEERS.contains(name.toLowerCase(Locale.ROOT)) && !name.equalsIgnoreCase("host")) {
                options.addHeader(name, value);
            }
        });
        boolean hasBody = request.headers().contains(HttpHeaders.CONTENT_LENGTH)
                || request.headers().contains(HttpHeaders.TRANSFER_ENCODING);
        return requests.request(options).compose(outbound -> hasBody ? outbound.send(request) : outbound.send())
                .compose(response -> relay(response, request.response()));
    }

    private static Future<Void> relay(HttpClientResponse from, HttpServerResponse to) {
        to.setStatusCode(from.statusCode());
        MultiMap headers = from.headers();
        headers.forEach((name, value) -> {
            if (!BETWEEN_TWO_PEERS.contains(name.toLowerCase(Locale.ROOT))) {
                to.headers().add(name, value);
            }
        });
        if (!headers.contains(HttpHeaders.CONTENT_LENGTH)) {
            to.setChunked(true);
        }
        return from.pipeTo(to);
    }

    private static SocketAddress socketAddress(InetAddress address, int port) {
        return SocketAddress.inetSocketAddress(port, address.getHostAddress());
    }

    /** Where the request line points. The {@code Host} header is what the command says, so it decides nothing. */
    private static Optional<Target> target(HttpServerRequest request, boolean tunnel) {
        if (tunnel) {
            return Optional.ofNullable(HostAndPort.parseAuthority(request.uri(), -1))
                    .filter(authority -> authority.port() > 0)
                    .map(authority -> new Target(authority.host(), authority.port(), ""));
        }
        try {
            URI uri = new URI(request.uri());
            if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return Optional.empty();
            }
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            return Optional.of(new Target(uri.getHost(), uri.getPort() < 0 ? WEB : uri.getPort(),
                    uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery()));
        } catch (URISyntaxException notAUrl) {
            return Optional.empty();
        }
    }

    private void refuse(HttpServerRequest request, Target target, String reason) {
        String host = target.host().substring(0, Math.min(target.host().length(), LONGEST_NAME));
        String conversation = conversation(request).orElse("unknown");
        if (warned.add(conversation + ' ' + host + ':' + target.port())) {
            Log.warnf("Refused a command the network host=%s port=%d reason=%s conversation=%s", host, target.port(),
                    reason, conversation);
        }
        answer(request, 403, "Commands cannot reach " + host + ":" + target.port() + " (" + reason
                + "). Only the owner can change the list of hosts.");
    }

    private Optional<String> conversation(HttpServerRequest request) {
        String credentials = request.getHeader(HttpHeaders.PROXY_AUTHORIZATION);
        if (credentials == null || !credentials.regionMatches(true, 0, "Basic ", 0, 6)) {
            return Optional.empty();
        }
        try {
            String pair = new String(Base64.getDecoder().decode(credentials.substring(6).strip()), StandardCharsets.UTF_8);
            return pair.startsWith(CommandProxy.USER + ":")
                    ? conversations.apply(pair.substring(CommandProxy.USER.length() + 1))
                    : Optional.empty();
        } catch (IllegalArgumentException notBase64) {
            return Optional.empty();
        }
    }

    private static void answer(HttpServerRequest request, int status, String text) {
        HttpServerResponse response = request.response();
        if (response.headWritten() || response.closed()) {
            response.reset();
            return;
        }
        response.setStatusCode(status).putHeader(HttpHeaders.CONTENT_TYPE, "text/plain; charset=utf-8")
                .putHeader(HttpHeaders.CONNECTION, "close").end(text + "\n").onComplete(sent -> request.connection().close());
    }

    private record Target(String host, int port, String path) {
    }

    private static final class PrivateAddressException extends UnknownHostException {
        private static final long serialVersionUID = 1L;
    }
}
