package dev.omatheusmesmo.qlawkus.tools.mcp;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.mcp.client.DefaultMcpClient;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.mcp.client.transport.McpTransport;
import dev.langchain4j.mcp.client.transport.http.StreamableHttpMcpTransport;
import dev.langchain4j.mcp.client.transport.stdio.StdioMcpTransport;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tools.mcp.auth.McpOAuthService;
import io.vertx.core.Vertx;

/** Creates only upstream transports and clients, retaining ownership until discovery succeeds. */
final class McpClientFactory {
    private final McpConfig config;
    private final KeystoreSecretWriter secrets;
    private final Vertx vertx;
    private final ExecutorService ioExecutor;
    private final McpOAuthService oauth;
    private final McpEndpointPolicy endpoints;
    private final RunAsLauncher runAs;
    private final EgressLedger egress;

    McpClientFactory(McpConfig config, KeystoreSecretWriter secrets, Vertx vertx, ExecutorService ioExecutor,
            McpOAuthService oauth, McpEndpointPolicy endpoints, RunAsLauncher runAs, EgressLedger egress) {
        this.config = config;
        this.secrets = secrets;
        this.vertx = vertx;
        this.ioExecutor = ioExecutor;
        this.oauth = oauth;
        this.endpoints = endpoints;
        this.runAs = runAs;
        this.egress = egress;
    }

    Handle connect(McpConnection connection) {
        McpTransport transport = null;
        McpClient client = null;
        Runnable stopServer = () -> {
        };
        Runnable afterStart = () -> {
        };
        McpDiscoveryProgress progress = new McpDiscoveryProgress();
        try {
            endpoints.require(connection);
            progress.enter("transport setup");
            if (isHttp(connection)) {
                McpHttpClientBuilder http = new McpHttpClientBuilder(vertx, endpoints, egress)
                        .connectTimeout(config.discoveryTimeout());
                transport = StreamableHttpMcpTransport.builder()
                        .url(connection.url())
                        .httpClientBuilder(http)
                        .executor(ioExecutor)
                        .customHeaders((Supplier<Map<String, String>>) () -> headers(connection, progress))
                        .logRequests(false).logResponses(false)
                        .subsidiaryChannel(false).build();
            } else {
                Map<String, String> referenced = resolve(connection.environmentSecretRefs(), false);
                StdioMcpTransport stdio;
                if (runAs.enabled()) {
                    RunAsLauncher.Launch launch = runAs.launch(connection.command(), referenced);
                    stdio = StdioMcpTransport.builder().command(launch.command())
                            .environment(McpEnvironment.masked(System.getenv(), Map.of()))
                            .executorService(ioExecutor).logEvents(false).build();
                    StdioMcpTransport started = stdio;
                    stopServer = () -> stopRunAsServer(started);
                    afterStart = () -> feed(started, launch);
                } else {
                    stdio = StdioMcpTransport.builder().command(connection.command())
                            .environment(McpEnvironment.masked(System.getenv(), referenced))
                            .executorService(ioExecutor).logEvents(false).build();
                }
                transport = stdio;
            }
            transport = new BoundedMcpTransport(transport, config.discoveryTimeout(), config.callTimeout(), stopServer,
                    afterStart);
            DefaultMcpClient.Builder builder = DefaultMcpClient.builder().key(connection.id()).transport(transport)
                    .initializationTimeout(config.discoveryTimeout()).protocolDetectionTimeout(config.discoveryTimeout())
                    .toolExecutionTimeout(config.callTimeout()).resourcesTimeout(config.discoveryTimeout())
                    .promptsTimeout(config.discoveryTimeout()).pingTimeout(config.discoveryTimeout())
                    .autoHealthCheck(false).subscribeToToolListChanges(false).subscribeToResourceListChanges(false)
                    .subscribeToPromptListChanges(false).logHandler(message -> {
                    })
                    .toolExecutionTimeoutErrorMessage("MCP_TOOL_TIMEOUT");
            if (connection.protocolVersion() != null)
                builder.protocolVersion(connection.protocolVersion());
            progress.enter("initialization");
            client = builder.build();
            progress.enter("tool listing");
            List<ToolSpecification> tools = client.listTools();
            progress.enter("tool validation");
            McpConnectionValidator.require(tools.size() <= config.maxToolsPerServer(), "MCP server tool limit exceeded");
            Set<String> names = new HashSet<>();
            List<ToolSpecification> validated = new ArrayList<>();
            for (ToolSpecification tool : tools) {
                String name = tool.name();
                McpConnectionValidator.require(name != null && name.matches("[A-Za-z0-9_-]+")
                        && names.add(name) && namespace(connection.id(), name).length() <= 64,
                        "MCP server advertised an invalid or duplicate tool name");
                McpConnectionValidator.require(tool.description() == null || tool.description().length() <= 4000,
                        "MCP tool description limit exceeded");
                McpConnectionValidator.require(tool.toString().length() <= 32768, "MCP tool schema limit exceeded");
                validated.add(tool);
            }
            return new Handle(client, List.copyOf(validated), currentSecrets(connection));
        } catch (Exception failure) {
            if (client != null)
                close(client);
            else if (transport != null)
                close(transport);
            throw McpDiscoveryFailure.of(connection.id(), progress, failure);
        }
    }

    private static void feed(StdioMcpTransport stdio, RunAsLauncher.Launch launch) {
        try {
            launch.feed(stdio.getProcess());
        } catch (IOException failure) {
            throw new McpRegistryException("MCP server could not receive its environment");
        }
    }

    private void stopRunAsServer(StdioMcpTransport stdio) {
        Process process = stdio.getProcess();
        if (process != null)
            runAs.destroyTree(process);
    }

    private static boolean isHttp(McpConnection connection) {
        return switch (connection.transport()) {
            case HTTP -> true;
            case STDIO -> false;
        };
    }

    private Map<String, String> headers(McpConnection connection, McpDiscoveryProgress progress) {
        Map<String, String> headers = new HashMap<>(resolve(connection.headerSecretRefs(), true));
        if (connection.oauth() != null) {
            McpConnectionValidator.require(oauth != null, "MCP OAuth support is unavailable");
            try {
                headers.put("Authorization", oauth.authorizationHeader(connection));
            } catch (RuntimeException failure) {
                progress.tokenFailed(failure);
                throw failure;
            }
        }
        return headers;
    }

    List<String> currentSecrets(McpConnection connection) {
        List<String> values = new ArrayList<>(resolve(connection.headerSecretRefs(), true).values());
        values.addAll(resolve(connection.environmentSecretRefs(), false).values());
        for (String value : List.copyOf(values)) {
            if (value.regionMatches(true, 0, "Bearer ", 0, 7) && value.length() > 7)
                values.add(value.substring(7));
        }
        if (oauth != null)
            values.addAll(oauth.secretsForRedaction(connection));
        return List.copyOf(values);
    }

    Map<String, String> resolve(Map<String, String> references, boolean header) {
        Map<String, String> values = new HashMap<>();
        references.forEach((target, alias) -> {
            String value;
            try {
                value = secrets.readSecret(alias)
                        .orElseThrow(() -> new McpRegistryException("MCP secret reference is unavailable"));
            } catch (RuntimeException failure) {
                throw new McpRegistryException("MCP secret reference is unavailable");
            }
            McpConnectionValidator.require(!value.isEmpty() && value.length() <= 8192
                    && value.indexOf('\0') < 0 && (!header || value.chars().noneMatch(Character::isISOControl)),
                    "MCP secret value is invalid for its target");
            values.put(target, value);
        });
        return values;
    }

    static String namespace(String server, String tool) {
        return "mcp_" + server + "_" + tool;
    }

    static void close(AutoCloseable closeable) {
        try {
            closeable.close();
        } catch (Exception ignored) {
        }
    }

    record Handle(McpClient client, List<ToolSpecification> tools, List<String> initialSecrets) implements AutoCloseable {
        @Override
        public void close() {
            McpClientFactory.close(client);
        }
    }
}
