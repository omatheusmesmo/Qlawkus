package dev.omatheusmesmo.qlawkus.tools.mcp.auth;

import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.databind.JsonNode;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpConnection;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpRegistry;
import dev.omatheusmesmo.qlawkus.tools.mcp.McpRegistryException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** The agent can initiate consent, while the owner completes the provider's login in a browser. */
@QlawTool(capturePayload = false)
@Toolkit(name = "mcp", description = "authorize an MCP connection")
@ApplicationScoped
public class McpOAuthTool implements ApprovalSummary, FollowUpTools {

    private static final Set<String> FOLLOW_UPS = Set.of("authorizeMcpConnection", "mcpAuthorizationStatus",
            "disconnectMcpAuthorization");

    private final McpRegistry registry;
    private final McpOAuthService oauth;
    private final ObjectMapper json;

    @Inject
    public McpOAuthTool(McpRegistry registry, McpOAuthService oauth, ObjectMapper json) {
        this.registry = registry;
        this.oauth = oauth;
        this.json = json;
    }

    @Override
    public Set<String> followUps() {
        return FOLLOW_UPS;
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return registry.hasConnections();
    }

    @ToolAccess(AccessClass.CREATE)
    @Tool("Begin browser OAuth authorization for a configured MCP connection. Return its authorizationUrl to the owner "
            + "to open and approve. The owner completes login and consent; tokens remain in the vault and are renewed automatically. "
            + "The browser must be able to authenticate to this Qlawkus console for the callback.")
    public String authorizeMcpConnection(@P("Configured MCP connection id") String id) {
        try {
            return json.writeValueAsString(oauth.begin(connection(id), null));
        } catch (McpRegistryException | JacksonException failure) {
            return "Error: MCP authorization could not be started.";
        }
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Check MCP OAuth authorization status without exposing tokens or contacting the provider.")
    public String mcpAuthorizationStatus(@P("Configured MCP connection id") String id) {
        try {
            return json.writeValueAsString(oauth.status(connection(id)));
        } catch (McpRegistryException | JacksonException failure) {
            return "Error: MCP authorization status is unavailable.";
        }
    }

    @ToolAccess(AccessClass.DELETE)
    @Tool("Disable an MCP connection, remove its OAuth tokens from the vault and attempt provider token revocation. "
            + "remoteRevoked=false means local access is removed but remote revocation was unavailable or unsupported.")
    public String disconnectMcpAuthorization(@P("Configured MCP connection id") String id) {
        try {
            McpConnection current = connection(id);
            registry.put(McpOAuthResource.disabled(current));
            return json.writeValueAsString(oauth.disconnect(current));
        } catch (McpRegistryException | JacksonException failure) {
            return "Error: MCP authorization could not be disconnected.";
        }
    }

    private McpConnection connection(String id) {
        return registry.list().stream().filter(connection -> connection.id().equals(id)).findFirst()
                .orElseThrow(() -> new McpRegistryException("Unknown MCP connection"));
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return McpOAuthSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return McpOAuthSummaries.TABLE.describe(toolName, arguments, language);
    }
}
