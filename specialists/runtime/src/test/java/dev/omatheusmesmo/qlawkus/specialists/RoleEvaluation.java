package dev.omatheusmesmo.qlawkus.specialists;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.validation.Validator;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.specialists.RoleCases.Case;
import dev.omatheusmesmo.qlawkus.specialists.RoleScore.CaseScore;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistRunner.Result;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gives the cases of a shipped role to the runner the agent uses, with one model behind it, and counts the right answers.
 * The chain of the agent is not used, because it can change to another model without a word.
 */
final class RoleEvaluation {

    static final int MOST_ERRORS = 10;

    /** The provider failed too often to say anything about the role. */
    static final class Inconclusive extends RuntimeException {

        Inconclusive(String message) {
            super(message);
        }
    }

    private final ChatModel model;
    private final String modelName;
    private final SpecialistsConfig config;
    private final ExecutorService executor;
    private final Validator validator;
    private final Path directory;

    RoleEvaluation(ChatModel model, String modelName, SpecialistsConfig config, ExecutorService executor,
            Validator validator, Path directory) {
        this.model = model;
        this.modelName = modelName;
        this.config = config;
        this.executor = executor;
        this.validator = validator;
        this.directory = directory;
    }

    RoleScore score(ShippedSpecialist role, String casesFile, int runs) {
        SecretRedactor redactor = new SecretRedactor(null) {
            @Override
            public String redact(String text) {
                return text;
            }
        };
        var catalog = new SpecialistCatalog(directory.resolve("specialists.json"), JsonMapper.shared(), config, redactor,
                validator, new ShippedSpecialists(List.of(role)));
        if (!role.enabledByDefault()) {
            catalog.update(new SpecialistDefinition(role.id(), role.instructions(), SpecialistsConfig.Tier.DEFAULT, true,
                    role.description(), null));
        }
        var runner = new SpecialistRunner(catalog, executor, model, model, model, model, redactor, config);
        List<CaseScore> scores = new ArrayList<>();
        for (Case one : RoleCases.parse(casesFile).cases()) {
            scores.add(score(runner, role.id(), one, runs));
        }
        return new RoleScore(role.id(), modelName, LocalDate.now(), role.hash(), ShippedSpecialist.hash(casesFile), scores);
    }

    private static CaseScore score(SpecialistRunner runner, String role, Case one, int runs) {
        long start = System.nanoTime();
        int passed = 0;
        int errors = 0;
        int tokens = 0;
        for (int run = 0; run < runs;) {
            Result result = runner.run(SpecialistRunner.Pattern.SEQUENCE, List.of(role), one.snapshot()).getFirst();
            switch (result.status()) {
                case MODEL_ERROR, TIMEOUT, BUSY, CANCELLED -> {
                    errors++;
                    if (errors > MOST_ERRORS) {
                        throw new Inconclusive("%s, %s: the provider failed %d times, last with %s".formatted(role,
                                one.name(), errors, result.status()));
                    }
                }
                case COMPLETE, TOKEN_LIMIT, INVALID_RESPONSE -> {
                    run++;
                    tokens += result.reportedTokens() == null ? 0 : result.reportedTokens();
                    List<String> problems = result.status() == SpecialistRunner.Status.COMPLETE
                            ? one.expect().problems(result.evidence())
                            : List.of("the answer was dropped: " + result.status());
                    if (problems.isEmpty()) {
                        passed++;
                    } else {
                        System.out.printf("role-wrong %s, %s: %s%n%s%n", role, one.name(), problems,
                                result.evidence().indent(4));
                    }
                }
            }
        }
        return new CaseScore(one.name(), one.kind(), passed, runs, errors, tokens,
                TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start));
    }
}
