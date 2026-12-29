package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.Map;

/**
 * How a command is told to use a proxy of the agent. Most tools read {@code HTTPS_PROXY}. Node.js does only when
 * asked to, and Maven and Gradle take the proxy of the JVM, which Maven ignores without a switch of its own.
 *
 * @param port the port of the loopback interface the proxy listens on
 */
public record CommandProxy(int port) {

    /** The user name of the credentials that say which conversation started a command. */
    public static final String USER = "c";

    private static final String HOST = "127.0.0.1";

    public Map<String, String> variables() {
        String url = "http://" + HOST + ":" + port;
        String direct = "localhost,127.0.0.1,::1";
        String jvm = "-Dhttp.proxyHost=%1$s -Dhttp.proxyPort=%2$d -Dhttps.proxyHost=%1$s -Dhttps.proxyPort=%2$d"
                .formatted(HOST, port);
        return Map.ofEntries(Map.entry("HTTP_PROXY", url), Map.entry("http_proxy", url),
                Map.entry("HTTPS_PROXY", url), Map.entry("https_proxy", url),
                Map.entry("NO_PROXY", direct), Map.entry("no_proxy", direct),
                Map.entry("NODE_USE_ENV_PROXY", "1"),
                Map.entry("GRADLE_OPTS", jvm),
                Map.entry("MAVEN_OPTS", jvm + " -Daether.connector.http.useSystemProperties=true"
                        + " -Daether.transport.apache.useSystemProperties=true"));
    }

    /** The shell statement that says which conversation the requests of one command belong to. */
    public String exportStatement(String token) {
        String url = "http://%s:%s@%s:%d".formatted(USER, token, HOST, port);
        return "export HTTP_PROXY='%1$s' http_proxy='%1$s' HTTPS_PROXY='%1$s' https_proxy='%1$s'; ".formatted(url);
    }
}
