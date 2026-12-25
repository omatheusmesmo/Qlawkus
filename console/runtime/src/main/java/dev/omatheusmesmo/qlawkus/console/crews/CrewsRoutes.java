package dev.omatheusmesmo.qlawkus.console.crews;

import jakarta.ws.rs.core.Response;

import io.quarkus.qute.TemplateInstance;

/**
 * What {@link CrewsConsoleResource} asks of the Crews page, in types that do not depend on the specialists
 * extension. The resource injects this interface instead of {@link CrewsPage}: the generated bean code names
 * the injected type as a class literal, and a native build links a class it can reach, which fails for
 * {@link CrewsPage} in a distribution without specialists.
 */
public interface CrewsRoutes {

    TemplateInstance list();

    TemplateInstance detail(String id);

    TemplateInstance live(String id);

    Response answerQuestion(String id, String questionId, String answer, String optionIndex, String hxRequest);

    Response addCrewNote(String id, String note, String hxRequest);

    Response addWorkerNote(String id, String worker, String note, String hxRequest);

    Response cancelWorker(String id, String worker, String hxRequest);

    Response retryWorker(String id, String worker, String note, String hxRequest);
}
