package dev.omatheusmesmo.qlawkus.plan;

import java.util.Optional;

import dev.langchain4j.service.tool.ToolExecutor;

/**
 * Looks up the full guarded executor of a tool so {@link PlanRun} executes approved plan steps through the
 * normal permission, approval and guard chain rather than bypassing it.
 */
public interface PlanToolExecutors {

    Optional<ToolExecutor> guardedExecutor(String toolName);
}
