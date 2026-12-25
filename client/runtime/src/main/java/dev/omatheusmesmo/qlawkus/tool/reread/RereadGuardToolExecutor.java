package dev.omatheusmesmo.qlawkus.tool.reread;

import java.nio.file.Path;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecutionResult;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.dto.FileResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs {@code readFile} and lets the {@link RereadGuard} replace a text the model already has by a pointer. The file is
 * always read first, so an edit, a shell command or any other program that changed it is seen by its content.
 *
 * <p>
 * {@link #execute} has no way to tag its result, so it always returns the text.
 */
public class RereadGuardToolExecutor implements ToolExecutor {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final ToolExecutor delegate;
    private final RereadGuard guard;

    public RereadGuardToolExecutor(ToolExecutor delegate, RereadGuard guard) {
        this.delegate = delegate;
        this.guard = guard;
    }

    @Override
    public String execute(ToolExecutionRequest request, Object memoryId) {
        return delegate.execute(request, memoryId);
    }

    @Override
    public ToolExecutionResult executeWithContext(ToolExecutionRequest request, InvocationContext context) {
        ToolExecutionResult result = delegate.executeWithContext(request, context);
        if (result.isError() || !(result.result() instanceof FileResult file) || !file.success()) {
            return result;
        }
        JsonNode arguments = JSON.readTree(request.arguments());
        String path = Path.of(arguments.path("path").asString()).normalize().toString();
        return guard.answer(context, request, path, arguments.path("force").asBoolean(false), result);
    }
}
