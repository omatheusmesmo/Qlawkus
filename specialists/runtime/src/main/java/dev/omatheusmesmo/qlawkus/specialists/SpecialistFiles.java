package dev.omatheusmesmo.qlawkus.specialists;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * Moves one specialist between instances as a Markdown file. An imported one is disabled until the owner has read it,
 * and never replaces another.
 */
@ApplicationScoped
class SpecialistFiles {

    static final int MAX_CHARACTERS = 32 * 1_024;

    private final SpecialistCatalog catalog;
    private final ToolAccessRegistry access;

    @Inject
    SpecialistFiles(SpecialistCatalog catalog, ToolAccessRegistry access) {
        this.catalog = catalog;
        this.access = access;
    }

    /** @param ignored the keys of the file that mean nothing here */
    @RegisterForReflection
    record Imported(SpecialistView specialist, List<String> ignored) {
    }

    String write(String id) {
        return SpecialistFile.write(catalog.get(id));
    }

    Imported read(String source) {
        if (source.length() > MAX_CHARACTERS) {
            throw new SpecialistProblem(413, "The file must hold at most " + MAX_CHARACTERS + " characters.");
        }
        SpecialistFile file = parsed(source);
        if (!file.tools().stream().allMatch(tool -> access.find(tool).filter(AccessClass.READ::equals).isPresent())) {
            throw SpecialistProblem.invalid("The file asks for a tool that is not known here or that does more than read. "
                    + "A specialist works only with the text it is given: remove the tools from the file.");
        }
        Optional<SpecialistsConfig.Tier> tier = tier(file.model());
        List<String> ignored = new ArrayList<>(file.otherKeys());
        if (!file.tools().isEmpty()) {
            ignored.add("tools");
        }
        if (file.model() != null && tier.isEmpty()) {
            ignored.add("model");
        }
        return new Imported(catalog.create(new SpecialistDefinition(file.name(), file.instructions(),
                tier.orElse(SpecialistsConfig.Tier.DEFAULT), false, file.description(), null)), ignored);
    }

    private static SpecialistFile parsed(String source) {
        try {
            return SpecialistFile.read(source);
        } catch (IllegalArgumentException malformed) {
            throw SpecialistProblem.invalid("The file cannot be imported: " + malformed.getMessage() + ".");
        }
    }

    /** The name of a model of another agent is no tier of this one. */
    private static Optional<SpecialistsConfig.Tier> tier(String model) {
        return Arrays.stream(SpecialistsConfig.Tier.values()).filter(tier -> tier.word().equals(model)).findFirst();
    }
}
