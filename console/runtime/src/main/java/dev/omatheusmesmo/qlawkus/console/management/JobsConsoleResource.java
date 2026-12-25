package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.tool.shell.JobDurations;
import dev.omatheusmesmo.qlawkus.tool.shell.JobRegistry;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * The background jobs of every conversation, as the panel the activity page polls. A read view over the registry:
 * the stop button posts to {@code /api/admin/jobs/{id}/stop}, so the console never re-implements the stop.
 */
@Path("/console/activity/jobs")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class JobsConsoleResource {

    private final Template jobsTemplate;
    private final JobRegistry jobs;

    public JobsConsoleResource(@Location("console/activity-jobs.html") Template jobsTemplate, JobRegistry jobs) {
        this.jobsTemplate = jobsTemplate;
        this.jobs = jobs;
    }

    @GET
    public TemplateInstance panel() {
        List<JobRow> rows = jobs.listAll().stream().map(JobsConsoleResource::row).toList().reversed();
        return jobsTemplate.data("jobs", rows);
    }

    private static JobRow row(JobInfo job) {
        boolean running = "running".equals(job.state());
        return new JobRow(job.id(), job.label(), job.command(), job.state(), tone(job), JobDurations.format(job.elapsedMs()),
                bytes(job.outputBytes()), running, job.message());
    }

    private static String tone(JobInfo job) {
        return switch (job.state()) {
            case "running" -> "run";
            case "exited" -> job.exitCode() != null && job.exitCode() == 0 ? "ok" : "err";
            default -> "err";
        };
    }

    private static String bytes(long count) {
        if (count < 1024) {
            return count + " B";
        }
        if (count < 1024 * 1024) {
            return count / 1024 + " KiB";
        }
        return count / (1024 * 1024) + " MiB";
    }
}
