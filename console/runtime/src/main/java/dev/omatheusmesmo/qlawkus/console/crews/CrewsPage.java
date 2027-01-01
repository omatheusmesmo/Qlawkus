package dev.omatheusmesmo.qlawkus.console.crews;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.specialists.Crew;
import dev.omatheusmesmo.qlawkus.specialists.CrewService;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistProblem;
import dev.omatheusmesmo.qlawkus.specialists.WorkerState;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.identity.SecurityIdentity;

/**
 * The owner's view of background crews: the list, one crew's detail, the fragment the detail polls while the
 * crew runs, and owner actions (answering worker questions, sending notes, and per-worker cancel and retry).
 * Crew-wide cancel is driven from the page against {@code /api/admin/crews/{id}/cancel}.
 *
 * <p>
 * This bean exists only with the specialists extension, which owns the board it reads, and
 * {@link CrewsConsoleResource} reaches it through {@code Instance<CrewsRoutes>}. Keeping every specialists type here lets the
 * resource stay registered without naming one.
 */
@ApplicationScoped
public class CrewsPage implements CrewsRoutes {

    private final Template listPage;
    private final Template detailPage;
    private final Template livePage;
    private final Template actionPage;
    private final CrewService crews;
    private final DynamicTaskScheduler tasks;
    private final AdminAuthConfig admin;
    private final SecurityIdentity identity;

    public CrewsPage(@Location("console/crews.html") Template listPage,
            @Location("console/crew.html") Template detailPage,
            @Location("console/crew-live.html") Template livePage,
            @Location("console/crew-action.html") Template actionPage, CrewService crews,
            DynamicTaskScheduler tasks, AdminAuthConfig admin, SecurityIdentity identity) {
        this.listPage = listPage;
        this.detailPage = detailPage;
        this.livePage = livePage;
        this.actionPage = actionPage;
        this.crews = crews;
        this.tasks = tasks;
        this.admin = admin;
        this.identity = identity;
    }

    @Override
    public TemplateInstance list() {
        requireOwner();
        List<CrewRow> rows = CrewViews.rows(board(), Instant.now(), tasks.zone());
        long active = rows.stream().filter(CrewRow::active).count();
        return listPage.data("active", "crews").data("rows", rows).data("activeCount", active);
    }

    @Override
    public TemplateInstance detail(String id) {
        requireOwner();
        return detailPage.data("active", "crews").data("crew", view(id)).data("notice", null).data("oob", false);
    }

    @Override
    public TemplateInstance live(String id) {
        requireOwner();
        return livePage.data("crew", view(id)).data("oob", false);
    }

    @Override
    public Response answerQuestion(String id, String questionId,
            String answer, String optionIndex, String hxRequest) {
        requireOwner();
        Crew crew = read(() -> crews.status(id));
        if (!questionBelongsToCrew(crew, questionId)) {
            return errorResponse(404, "Question " + questionId + " was not found.", null, false);
        }
        String actor = ownerActor();
        CrewInteraction.Outcome outcome;
        if (optionIndex != null && !optionIndex.isBlank()) {
            int index;
            try {
                index = Integer.parseInt(optionIndex.strip());
            } catch (NumberFormatException invalid) {
                return errorResponse(400, "Invalid option.", "answer", false);
            }
            outcome = crews.answerQuestionOption(questionId, index, actor);
        } else {
            outcome = crews.answerQuestion(questionId, answer, actor);
        }
        if (!outcome.accepted()) {
            int status = outcome.refused() ? 400
                    : outcome.message().contains("already closed") ? 409
                            : outcome.message().contains("not found") ? 404 : 400;
            return errorResponse(status, outcome.message(), "answer", outcome.refused() || status == 409);
        }
        return actionResponse(id, outcome.message(), hxRequest);
    }

    @Override
    public Response addCrewNote(String id, String note,
            String hxRequest) {
        requireOwner();
        try {
            String message = crews.addNote(id, null, note, ownerActor());
            return actionResponse(id, message, hxRequest);
        } catch (SpecialistProblem failure) {
            return problemResponse(failure, "note");
        }
    }

    @Override
    public Response addWorkerNote(String id, String worker,
            String note, String hxRequest) {
        requireOwner();
        try {
            String message = crews.addNote(id, worker, note, ownerActor());
            return actionResponse(id, message, hxRequest);
        } catch (SpecialistProblem failure) {
            return problemResponse(failure, "note");
        }
    }

    @Override
    public Response cancelWorker(String id, String worker,
            String hxRequest) {
        requireOwner();
        try {
            crews.cancelWorker(id, worker);
            return actionResponse(id, "Cancelled worker " + worker + ".", hxRequest);
        } catch (SpecialistProblem failure) {
            return problemResponse(failure, null);
        }
    }

    @Override
    public Response retryWorker(String id, String worker,
            String note, String hxRequest) {
        requireOwner();
        try {
            boolean interrupted = crews.status(id).workers().stream()
                    .anyMatch(entry -> entry.name().equals(worker) && entry.state() == WorkerState.INTERRUPTED);
            crews.retryWorker(id, worker, note);
            String message = interrupted
                    ? "Retried worker " + worker + ". It was interrupted by a restart and may have partly run."
                    : "Retried worker " + worker + ".";
            return actionResponse(id, message, hxRequest);
        } catch (SpecialistProblem failure) {
            return problemResponse(failure, "note");
        }
    }

    private Response actionResponse(String id, String message, String hxRequest) {
        CrewView updated = view(id);
        Object body = "true".equalsIgnoreCase(hxRequest)
                ? actionPage.data("crew", updated).data("notice", message)
                : detailPage.data("active", "crews").data("crew", updated).data("notice", message).data("oob", false);
        return Response.ok(body)
                .type(MediaType.TEXT_HTML)
                .header("X-Crew-Notice", sanitizeHeader(message))
                .build();
    }

    private static Response problemResponse(SpecialistProblem failure, String field) {
        return errorResponse(failure.status(), failure.getMessage(), field, false);
    }

    private static Response errorResponse(int status, String message, String field, boolean refresh) {
        Map<String, String> body = field != null && status == 400
                ? Map.of("error", message, "field", field)
                : Map.of("error", message);
        Response.ResponseBuilder builder = Response.status(status)
                .type(MediaType.APPLICATION_JSON)
                .entity(body);
        if (refresh) {
            builder.header("X-Crew-Refresh", "true");
        }
        return builder.build();
    }

    private static boolean questionBelongsToCrew(Crew crew, String questionId) {
        return crew.workers().stream()
                .anyMatch(worker -> worker.questions().stream().anyMatch(q -> q.id().equals(questionId)));
    }

    private static String sanitizeHeader(String value) {
        return value == null ? "" : value.replace('\r', ' ').replace('\n', ' ');
    }

    private String ownerActor() {
        return "console:" + identity.getPrincipal().getName();
    }

    private CrewView view(String id) {
        Crew crew = read(() -> crews.status(id));
        return CrewViews.view(crew, Instant.now(), tasks.zone());
    }

    private List<Crew> board() {
        return read(crews::list);
    }

    private static <T> T read(Supplier<T> source) {
        try {
            return source.get();
        } catch (SpecialistProblem problem) {
            throw new WebApplicationException(problem.getMessage(), problem.status());
        }
    }

    private void requireOwner() {
        if (!admin.username().equals(identity.getPrincipal().getName())) {
            throw new ForbiddenException();
        }
    }
}
