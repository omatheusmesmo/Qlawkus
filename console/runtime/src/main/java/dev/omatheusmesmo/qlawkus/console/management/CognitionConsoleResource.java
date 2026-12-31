package dev.omatheusmesmo.qlawkus.console.management;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import dev.omatheusmesmo.qlawkus.console.onboarding.SetupState;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.runtime.configuration.MemorySize;
import io.quarkus.security.Authenticated;

/**
 * The cognition management page. This is the decoupled case: reconcile and migrate live in the
 * optional {@code cognition-pgvector} extension, which the console must not depend on. So the page
 * only drives the {@code /api/admin/cognition} endpoints over HTTP, and it decides whether to show
 * them by reading the baked composition manifest (via {@link SetupState}), not by importing anything
 * from that module - {@code cognition.pgvector} in the manifest means the endpoints are compiled in. Export and import
 * are in the core and always there.
 */
@Path("/console/cognition")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class CognitionConsoleResource {

    private static final String CAPABILITY = "cognition.pgvector";

    private final Template cognition;
    private final Template anotherAgent;
    private final SetupState setupState;
    private final MemorySize uploadLimit;

    public CognitionConsoleResource(@Location("console/cognition.html") Template cognition,
            @Location("console/another-agent.html") Template anotherAgent, SetupState setupState,
            @ConfigProperty(name = "quarkus.http.limits.max-body-size") MemorySize uploadLimit) {
        this.cognition = cognition;
        this.anotherAgent = anotherAgent;
        this.setupState = setupState;
        this.uploadLimit = uploadLimit;
    }

    @GET
    public TemplateInstance page() {
        return cognition
                .data("active", "cognition")
                .data("uploadLimit", uploadLimit.asLongValue())
                .data("available", setupState.capabilityBaked(CAPABILITY));
    }

    /** Where the owner picks what to keep from the files of another agent. */
    @GET
    @Path("/another-agent")
    public TemplateInstance anotherAgent() {
        return anotherAgent
                .data("active", "cognition")
                .data("uploadLimit", uploadLimit.asLongValue());
    }
}
