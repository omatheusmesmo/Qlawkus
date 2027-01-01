package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.approval.ApprovalConfig;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.cognition.StartupThought;
import dev.omatheusmesmo.qlawkus.compose.RedeployHistoryService;
import dev.omatheusmesmo.qlawkus.dto.JournalSummary;
import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.model.ModelChainStatus;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityFinding;
import dev.omatheusmesmo.qlawkus.ops.security.SecurityReport;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillState;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.waiting.WaitingList;
import dev.omatheusmesmo.qlawkus.waiting.WaitingSnapshot;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;
import io.quarkus.security.Authenticated;

/**
 * The fragments behind the overview's cards. Each card is its own endpoint that HTMX polls, so one
 * slow source never holds the others back, and none of them adds an admin endpoint: every card reads
 * what the agent already exposes through its SPIs. A card whose capability is absent says so instead
 * of failing, because the bean it would read is not there to resolve.
 */
@Path("/console/overview")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class OverviewConsoleResource {

    private final Template health;
    private final Template upcoming;
    private final Template redeploy;
    private final Template memory;
    private final Template model;
    private final Template approvals;
    private final Template waiting;
    private final Template thought;
    private final Template security;
    private final Template failed;
    private final Instance<ReadinessSource> readiness;
    private final Scheduler scheduler;
    private final DynamicTaskScheduler tasks;
    private final RedeployHistoryService redeploys;
    private final FactStore facts;
    private final EpisodicStore journals;
    private final SkillStore skills;
    private final ModelChainStatus chain;
    private final ApprovalGate gate;
    private final ApprovalConfig approvalConfig;
    private final SecretRedactor redactor;
    private final StartupThought startupThought;
    private final SecurityReport securityReport;
    private final WaitingList waitingList;

    public OverviewConsoleResource(@Location("console/overview/health.html") Template health,
            @Location("console/overview/upcoming.html") Template upcoming,
            @Location("console/overview/redeploy.html") Template redeploy,
            @Location("console/overview/memory.html") Template memory,
            @Location("console/overview/model.html") Template model,
            @Location("console/overview/approvals.html") Template approvals,
            @Location("console/overview/waiting.html") Template waiting,
            @Location("console/overview/thought.html") Template thought,
            @Location("console/overview/security.html") Template security,
            @Location("console/overview/error.html") Template failed,
            Instance<ReadinessSource> readiness, Scheduler scheduler, DynamicTaskScheduler tasks,
            RedeployHistoryService redeploys, FactStore facts, EpisodicStore journals, SkillStore skills,
            ModelChainStatus chain, ApprovalGate gate, ApprovalConfig approvalConfig, SecretRedactor redactor,
            StartupThought startupThought, SecurityReport securityReport, WaitingList waitingList) {
        this.health = health;
        this.upcoming = upcoming;
        this.redeploy = redeploy;
        this.memory = memory;
        this.model = model;
        this.approvals = approvals;
        this.waiting = waiting;
        this.thought = thought;
        this.security = security;
        this.failed = failed;
        this.readiness = readiness;
        this.scheduler = scheduler;
        this.tasks = tasks;
        this.redeploys = redeploys;
        this.facts = facts;
        this.journals = journals;
        this.skills = skills;
        this.chain = chain;
        this.gate = gate;
        this.approvalConfig = approvalConfig;
        this.redactor = redactor;
        this.startupThought = startupThought;
        this.securityReport = securityReport;
        this.waitingList = waitingList;
    }

    @GET
    @Path("/health")
    public TemplateInstance health() {
        return card("Health", this::healthCard);
    }

    private TemplateInstance healthCard() {
        boolean available = readiness.isResolvable() && readiness.get().available();
        List<ReadinessView> checks = available ? readiness.get().views() : List.of();
        return health.data("available", available).data("checks", checks);
    }

    @GET
    @Path("/upcoming")
    public TemplateInstance upcoming() {
        return card("Upcoming runs", this::upcomingCard);
    }

    private TemplateInstance upcomingCard() {
        List<UpcomingRun> candidates = new ArrayList<>();
        for (ScheduleConsoleResource.JobDescriptor job : ScheduleConsoleResource.JOBS) {
            Trigger trigger = scheduler.getScheduledJob(job.identity());
            if (trigger != null) {
                candidates.add(run(job.label(), "job", trigger.getNextFireTime()));
            }
        }
        for (var view : tasks.list()) {
            if (view.task().status() == TaskStatus.ACTIVE && view.nextFire() != null) {
                candidates.add(run(view.task().task(), "task", view.nextFire()));
            }
        }
        return upcoming.data("runs", UpcomingRuns.next(candidates)).data("zone", tasks.zone().getId());
    }

    @GET
    @Path("/redeploy")
    public TemplateInstance redeploy() {
        return card("The last redeploy", this::redeployCard);
    }

    private TemplateInstance redeployCard() {
        RedeployRunView last = redeploys.lastRun()
                .map(run -> RedeployRunView.of(run, redeploys.history().lastSuccessAt(), tasks.zone()))
                .orElse(null);
        return redeploy.data("redeploy", last);
    }

    @GET
    @Path("/memory")
    public TemplateInstance memory() {
        return card("Memory", this::memoryCard);
    }

    private TemplateInstance memoryCard() {
        LocalDate latest = journals.listJournals().stream().map(JournalSummary::date)
                .max(Comparator.naturalOrder()).orElse(null);
        List<SkillInfo> known = skills.inventory();
        return memory.data("journals", journals.count()).data("latest", latest)
                .data("sources", facts.listSources())
                .data("skills", known.stream().filter(skill -> skill.state().isInjected()).count())
                .data("proposals", known.stream().filter(skill -> skill.state() == SkillState.PROPOSED).count());
    }

    @GET
    @Path("/model")
    public TemplateInstance model() {
        return card("The model chain", () -> model.data("chain", ModelChainView.of(chain.snapshot(), tasks.zone())));
    }

    @GET
    @Path("/approvals")
    public TemplateInstance approvals() {
        return card("Approvals", this::approvalsCard);
    }

    @GET
    @Path("/waiting")
    public TemplateInstance waiting() {
        return card("Waiting", this::waitingCard);
    }

    private TemplateInstance waitingCard() {
        WaitingSnapshot snapshot = waitingList.snapshot();
        return waiting.data("total", snapshot.total()).data("incomplete", snapshot.incomplete());
    }

    /** Counts and tool names only: the arguments of a waiting request stay in the queue page. */
    private TemplateInstance approvalsCard() {
        List<String> gated = approvalConfig.tools().orElse(List.of());
        return approvals.data("pending", gate.pendingCount()).data("gated", gated);
    }

    /** Has a form in it, so the page never polls it: a refresh would take away what the owner is typing. */
    @GET
    @Path("/security")
    public TemplateInstance security() {
        return card("Security", this::securityCard);
    }

    private TemplateInstance securityCard() {
        List<SecurityFinding> findings = securityReport.findings();
        return security.data("open", findings.stream().filter(finding -> !finding.acknowledged()).map(this::row).toList())
                .data("accepted", findings.stream().filter(SecurityFinding::acknowledged).map(this::row).toList());
    }

    private SecurityRow row(SecurityFinding finding) {
        return SecurityRow.of(finding, tasks.zone());
    }

    /** The one card that may call the model, so the page asks for it once and never polls it. */
    @GET
    @Path("/thought")
    public TemplateInstance thought() {
        return card("The startup thought",
                () -> thought.data("text", startupThought.enabled() ? startupThought.read() : null));
    }

    /**
     * A card whose source cannot be read still answers 200, with a fragment that says so: HTMX keeps the
     * last good content when a poll fails, and a health page that goes on showing old numbers is worse
     * than one that admits it cannot read them. Only a bounded, redacted line of the reason is shown.
     */
    private TemplateInstance card(String name, Supplier<TemplateInstance> read) {
        try {
            return read.get();
        } catch (RuntimeException failure) {
            FailureSummary summary = FailureSummary.of(failure, redactor::redact);
            return failed.data("name", name).data("reason", FailureSummary.boundedLine(summary.cause(), redactor::redact));
        }
    }

    private UpcomingRun run(String label, String kind, Instant at) {
        return new UpcomingRun(label, kind, at, TimeLabel.of(at, tasks.zone()));
    }
}
