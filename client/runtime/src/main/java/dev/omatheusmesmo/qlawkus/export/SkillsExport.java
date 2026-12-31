package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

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
                for (Map.Entry<String, Path> script : scripts.get().byPath().entrySet()) {
                    sink.file(info.name() + "/" + SkillStore.SCRIPTS + script.getKey(), Files.readAllBytes(script.getValue()));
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
        Map<String, String> installed = skills.installedFiles(info.name());
        if (!installed.isEmpty()) {
            ObjectNode files = node.putObject("installedFiles");
            new TreeMap<>(installed).forEach(files::put);
        }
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
