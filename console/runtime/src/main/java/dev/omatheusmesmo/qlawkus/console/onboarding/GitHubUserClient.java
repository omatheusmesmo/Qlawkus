package dev.omatheusmesmo.qlawkus.console.onboarding;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@Path("/user")
public interface GitHubUserClient {

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    Response currentUser(@HeaderParam("Authorization") String authorization,
                         @HeaderParam("User-Agent") String userAgent,
                         @HeaderParam("X-GitHub-Api-Version") String apiVersion);
}
