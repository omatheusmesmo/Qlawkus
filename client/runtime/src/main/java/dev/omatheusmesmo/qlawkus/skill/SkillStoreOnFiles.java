package dev.omatheusmesmo.qlawkus.skill;

import java.util.Map;
import java.util.Optional;

/**
 * A {@link SkillStore} whose skills are folders on disk, whatever else it keeps next to them. Where a skill came from, its
 * scripts and the record of what was installed live in those folders only, so every such store answers them the same way.
 */
public interface SkillStoreOnFiles extends SkillStore {

    MarkdownSkillFiles files();

    @Override
    default void recordOrigin(String name, SkillOrigin origin) {
        files().recordOrigin(name, origin);
    }

    @Override
    default Optional<SkillOrigin> originOf(String name) {
        return files().originOf(name);
    }

    @Override
    default Optional<SkillScripts> scriptsOf(String name) {
        return files().scriptsOf(name);
    }

    @Override
    default boolean saveScripts(String name, Map<String, byte[]> scripts, String source) {
        return files().saveScripts(name, scripts, source);
    }

    @Override
    default Map<String, String> installedFiles(String name) {
        return files().installedFiles(name);
    }

    @Override
    default Optional<SkillChanges> changesSinceInstall(String name) {
        return files().changesSinceInstall(name);
    }

    @Override
    default boolean acceptFiles(String name) {
        return files().acceptFiles(name);
    }
}
