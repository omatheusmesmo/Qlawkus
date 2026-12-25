package dev.omatheusmesmo.qlawkus.it.websearch;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tools.websearch.WebSearchTool;
import io.quarkus.security.Authenticated;

/** Calls the real {@code searchWeb} tool so the native binary deserializes a SearXNG response end to end. */
@Path("/api/test/web-search")
@Authenticated
public class WebSearchTestResource {

    private final WebSearchTool webSearchTool;

    @Inject
    public WebSearchTestResource(@QlawTool WebSearchTool webSearchTool) {
        this.webSearchTool = webSearchTool;
    }

    @GET
    @Produces(MediaType.TEXT_PLAIN)
    public String search(@QueryParam("q") String query) {
        return webSearchTool.searchWeb(query);
    }
}
