package dev.omatheusmesmo.qlawkus.tool.shell;

import java.nio.file.Path;

import dev.omatheusmesmo.qlawkus.dto.SecurityResult;

/**
 * What the workspace confinement decided about a name. When it is allowed, {@code path} is the very path that was
 * checked: use it instead of resolving the name again, because a link swapped in between would lead elsewhere. When it
 * is refused, {@code path} is {@code null}.
 */
public record ConfinedPath(Path path, SecurityResult security) {

    static ConfinedPath allowed(Path path, String name) {
        return new ConfinedPath(path, new SecurityResult(false, "", "", name));
    }

    static ConfinedPath refused(SecurityResult security) {
        return new ConfinedPath(null, security);
    }

    public boolean blocked() {
        return security.blocked();
    }
}
