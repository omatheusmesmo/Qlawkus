package dev.omatheusmesmo.qlawkus.decision;

/** The minimum yes score of each question, set per provider because their scores do not share a scale. */
record DecisionThresholds(double durableFact, double reusableProcedure, double achievement, double duplicate) {

    private static final double UNKNOWN_QUESTION = 0.5;

    static DecisionThresholds of(NvidiaDecisionConfig config) {
        return of(config, config.duplicateThreshold());
    }

    static DecisionThresholds of(OllamaDecisionConfig config) {
        return of(config, config.duplicateThreshold());
    }

    private static DecisionThresholds of(ExtractorThresholds config, double duplicate) {
        return new DecisionThresholds(config.durableFactThreshold(), config.reusableProcedureThreshold(),
                config.achievementThreshold(), duplicate);
    }

    double forQuestion(String question) {
        return switch (question) {
            case "durable-fact" -> durableFact;
            case "reusable-procedure" -> reusableProcedure;
            case "achievement" -> achievement;
            case DecisionDuplicateJudge.QUESTION_ID -> duplicate;
            default -> UNKNOWN_QUESTION;
        };
    }
}
