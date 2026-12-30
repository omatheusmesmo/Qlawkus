package dev.omatheusmesmo.qlawkus.rest;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.dto.FeedbackView;
import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedbacks;
import io.quarkus.security.Authenticated;

/** The owner's marks on replies of every session, the one changed last first. */
@Path("/api/admin/feedback")
@Authenticated
public class FeedbackAdminResource {

    private final ReplyFeedbacks feedbacks;

    @Inject
    public FeedbackAdminResource(ReplyFeedbacks feedbacks) {
        this.feedbacks = feedbacks;
    }

    @GET
    public List<FeedbackView> list(@QueryParam("rating") String rating, @QueryParam("since") String since,
            @QueryParam("limit") @DefaultValue("" + FeedbackQuery.DEFAULT_LIMIT) int limit) {
        FeedbackQuery query = new FeedbackQuery(rating == null ? null : Rating.of(rating), moment(since), limit);
        return feedbacks.list(query).stream().map(FeedbackView::of).toList();
    }

    private static Instant moment(String since) {
        try {
            return since == null ? null : Instant.parse(since);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("since must be a moment in UTC, such as 2026-12-30T00:00:00Z.");
        }
    }

    @ServerExceptionMapper
    public Response badRequest(IllegalArgumentException failure) {
        return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", failure.getMessage())).build();
    }
}
