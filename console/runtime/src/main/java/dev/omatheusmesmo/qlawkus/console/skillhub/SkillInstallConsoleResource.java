package dev.omatheusmesmo.qlawkus.console.skillhub;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The install page: sources (a link or repository, pasted text, an uploaded file), the per-call and upload
 * caps, and the installed skills with their recorded origin. Reads only. Every install, update and uninstall
 * is driven from the page against the hub's authenticated {@code /api/admin/skills/install*} endpoints and the
 * existing {@code /api/admin/skills/{name}}, so the page never re-implements one.
 *
 * <p>
 * The resource itself is always registered, because Quarkus REST registers every {@code @Path} class of an
 * indexed jar. It names no skill hub type: the data comes from {@link SkillInstallPage}, which exists only
 * with the skill hub, and a distribution without it gets a 404.
 */
@Path("/console/skills/install")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class SkillInstallConsoleResource {

    private final Template template;
    private final Instance<SkillInstallPage> page;

    public SkillInstallConsoleResource(@Location("console/skill-install.html") Template template,
            Instance<SkillInstallPage> page) {
        this.template = template;
        this.page = page;
    }

    @GET
    public TemplateInstance page() {
        if (page.isUnsatisfied()) {
            throw new NotFoundException();
        }
        SkillInstallPage.Model model = page.get().model();
        return template.data("active", "skills")
                .data("installed", model.installed())
                .data("maxInstalls", model.maxInstalls())
                .data("uploadLimit", model.uploadLimit())
                .data("uploadLimitKib", model.uploadLimitKib());
    }
}
