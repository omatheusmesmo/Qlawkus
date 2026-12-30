package dev.omatheusmesmo.qlawkus.console.management;

import io.quarkus.qute.TemplateData;

/** A proposed skill on {@code /console/skills}, with the steps the owner reads before accepting it. */
@TemplateData
public record ProposedSkillRow(SkillRow skill, String steps) {
}
