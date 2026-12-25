package dev.omatheusmesmo.qlawkus.tools.brag;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;

import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.security.Authenticated;

@Path("/api/brag")
@Authenticated
public class BragExportResource {

    private final BragTool bragTool;

    @Inject
    public BragExportResource(@QlawTool BragTool bragTool) {
        this.bragTool = bragTool;
    }

    @GET
    @Path("/export")
    @Produces("text/markdown")
    public String export(
            @QueryParam("startDate") String startDate,
            @QueryParam("endDate") String endDate) {
        return bragTool.generateMarkdownReport(startDate, endDate);
    }
}
