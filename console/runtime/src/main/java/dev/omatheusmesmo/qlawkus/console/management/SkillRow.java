package dev.omatheusmesmo.qlawkus.console.management;

import io.quarkus.qute.TemplateData;

/**
 * View model for one skill on {@code /console/skills}. A skill installed from a source is {@code installed} and
 * names that source; one written here or pasted has no recorded source and is {@code local}.
 */
@TemplateData
public record SkillRow(String name, String description, String source) {

    public String state() {
        return source == null ? "local" : "installed";
    }
}
