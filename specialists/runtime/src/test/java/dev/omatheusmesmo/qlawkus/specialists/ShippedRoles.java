package dev.omatheusmesmo.qlawkus.specialists;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The roles this module ships and what was measured of each one. The cases are test resources, so they
 * never enter the artifact. The score is next to the role, because the console shows it.
 */
record ShippedRoles(Path roles, Path evaluations) {

    static ShippedRoles ofThisModule() {
        return new ShippedRoles(Path.of("src/main/resources/META-INF/qlawkus/specialists"),
                Path.of("src/test/resources/evaluations"));
    }

    List<ShippedSpecialist> all() {
        return names(roles).stream().filter(name -> name.endsWith(".md")).map(name -> {
            var file = SpecialistFile.parse(text(roles.resolve(name)));
            return new ShippedSpecialist(file.name(), file.description(), file.instructions(), file.area(), null,
                    file.enabledByDefault(), file.tools());
        }).toList();
    }

    String cases(String role) {
        return text(evaluations.resolve(role).resolve("cases.yml"));
    }

    /** Why a role may not be shipped as it is, or nothing. */
    List<String> problems() {
        List<String> problems = new ArrayList<>();
        List<ShippedSpecialist> shipped = all();
        names(evaluations).stream().filter(name -> shipped.stream().noneMatch(role -> role.id().equals(name)))
                .forEach(name -> problems.add(name + ": there is an evaluation and no such role"));
        names(roles).stream().filter(name -> name.endsWith(".score.yml"))
                .filter(name -> shipped.stream().noneMatch(role -> name.equals(role.id() + ".score.yml")))
                .forEach(name -> problems.add(name + ": there is a score and no such role"));
        for (ShippedSpecialist role : shipped) {
            if (role.area() == null) {
                problems.add(role.id() + ": it has no area");
            }
            problems(role).forEach(problem -> problems.add(role.id() + ": " + problem));
        }
        return problems;
    }

    private List<String> problems(ShippedSpecialist role) {
        Path score = roles.resolve(role.id() + ".score.yml");
        if (!Files.exists(evaluations.resolve(role.id()).resolve("cases.yml"))) {
            return List.of("it has no cases.yml");
        }
        String casesFile = cases(role.id());
        var cases = RoleCases.parse(casesFile);
        List<String> mistakes = new ArrayList<>(cases.mistakes());
        if (!role.id().equals(cases.role())) {
            mistakes.add("its cases are for " + cases.role());
        }
        for (RoleCases.Case one : cases.cases()) {
            for (RoleCases.ToolStub stub : one.toolResults()) {
                if (stub != null && stub.tool() != null && !role.tools().contains(stub.tool())) {
                    mistakes.add(one.name() + ": tool_results names '" + stub.tool() + "', which the role does not list");
                }
            }
            if (role.tools().isEmpty() && !one.toolResults().isEmpty()) {
                mistakes.add(one.name() + ": a role without tools cannot have tool_results");
            }
        }
        if (!mistakes.isEmpty()) {
            return mistakes;
        }
        if (!Files.exists(score)) {
            return List.of("it has no " + role.id() + ".score.yml, so nobody knows how it does");
        }
        return problems(role, casesFile, cases, RoleScore.parse(text(score)));
    }

    private static List<String> problems(ShippedSpecialist role, String casesFile, RoleCases cases, RoleScore score) {
        List<String> problems = new ArrayList<>();
        if (!role.hash().equals(score.instructions())) {
            problems.add("its instructions changed after the score");
        }
        if (!ShippedSpecialist.hash(casesFile).equals(score.casesFile())) {
            problems.add("its cases changed after the score");
        }
        if (score.model() == null || score.model().isBlank()) {
            problems.add("the score does not name its model");
        }
        if (!cases.cases().stream().map(RoleCases.Case::name).toList()
                .equals(score.cases().stream().map(RoleScore.CaseScore::name).toList())) {
            problems.add("the score is of other cases");
        }
        score.belowTheBar().forEach(low -> problems.add("it is below the bar: " + low));
        return problems;
    }

    private static List<String> names(Path directory) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String text(Path file) {
        try {
            return Files.readString(file).replace("\r\n", "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
