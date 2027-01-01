package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The worktrees that were made, in one file under the state root, where a command cannot rewrite it. The file is
 * removed when none is left, so its presence alone says whether there is one.
 */
final class WorktreeRegistry {

    private final Path file;
    private final JsonMapper json = JsonMapper.builder().build();

    WorktreeRegistry(Path file) {
        this.file = file;
    }

    boolean exists() {
        return Files.exists(file);
    }

    List<Worktree> read() {
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        try {
            List<Worktree> worktrees = new ArrayList<>();
            for (JsonNode node : json.readTree(Files.readAllBytes(file))) {
                worktrees.add(new Worktree(text(node, "path"), text(node, "repository"), text(node, "base"),
                        text(node, "baseBranch"), text(node, "branch"), text(node, "holder"),
                        node.path("active").asBoolean(false), Instant.parse(text(node, "createdAt"))));
            }
            return worktrees;
        } catch (IOException | RuntimeException failure) {
            Log.warnf("The worktree registry could not be read (%s)", failure.getClass().getSimpleName());
            throw new WorktreeException("The list of worktrees cannot be read.");
        }
    }

    void write(List<Worktree> worktrees) {
        try {
            if (worktrees.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            ArrayNode array = json.createArrayNode();
            for (Worktree worktree : worktrees) {
                ObjectNode node = array.addObject();
                node.put("path", worktree.path());
                node.put("repository", worktree.repository());
                node.put("base", worktree.base());
                node.put("baseBranch", worktree.baseBranch());
                node.put("branch", worktree.branch());
                node.put("holder", worktree.holder());
                node.put("active", worktree.active());
                node.put("createdAt", worktree.createdAt().toString());
            }
            Files.createDirectories(file.getParent());
            Path temporary = Files.createTempFile(file.getParent(), "worktrees-", ".tmp");
            try {
                Files.write(temporary, json.writeValueAsBytes(array));
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException failure) {
            Log.warnf("The worktree registry could not be written (%s)", failure.getClass().getSimpleName());
            throw new WorktreeException("The list of worktrees cannot be written.");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }
}
