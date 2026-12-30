package dev.omatheusmesmo.qlawkus.export;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.skill.Skill;
import dev.omatheusmesmo.qlawkus.skill.SkillCreator;
import dev.omatheusmesmo.qlawkus.skill.SkillFrontmatter;
import dev.omatheusmesmo.qlawkus.skill.SkillInfo;
import dev.omatheusmesmo.qlawkus.skill.SkillOrigin;
import dev.omatheusmesmo.qlawkus.skill.SkillScripts;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Every skill but the ones an extension ships, which are there again after an install. */
@ApplicationScoped
class SkillsExport implements ExportPart {

    private final SkillStore skills;

    @Inject
    SkillsExport(SkillStore skills) {
        this.skills = skills;
    }

    @Override
    public String name() {
        return "skills";
    }

    @Override
    public void write(ExportSink sink) throws IOException {
        ObjectNode index = JsonMapper.shared().createObjectNode();
        for (SkillInfo info : skills.inventory()) {
            Optional<Skill> skill = info.creator() == SkillCreator.BUNDLED ? Optional.empty() : skills.get(info.name());
            if (skill.isEmpty()) {
                continue;
            }
            sink.text(info.name() + "/SKILL.md", SkillFrontmatter.render(skill.get()));
            Optional<SkillScripts> scripts = skills.scriptsOf(info.name());
            if (scripts.isPresent()) {
                for (Path script : scripts.get().files()) {
                    sink.file(info.name() + "/scripts/" + script.toString().replace(File.separatorChar, '/'),
                            Files.readAllBytes(scripts.get().dir().resolve(script)));
                }
            }
            describe(index.putObject(info.name()), info);
        }
        if (!index.isEmpty()) {
            sink.json("skills.json", index);
        }
    }

    private void describe(ObjectNode node, SkillInfo info) {
        node.put("state", info.state().name()).put("creator", info.creator().name()).put("pinned", info.pinned())
                .put("uses", info.uses()).put("createdAt", text(info.createdAt()))
                .put("lastActiveAt", text(info.lastActiveAt()));
        skills.originOf(info.name()).ifPresent(origin -> describe(node.putObject("origin"), origin));
    }

    private static void describe(ObjectNode node, SkillOrigin origin) {
        node.put("source", origin.source()).put("candidate", origin.candidate())
                .put("installedAt", Instant.ofEpochMilli(origin.installedEpochMs()).toString());
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
