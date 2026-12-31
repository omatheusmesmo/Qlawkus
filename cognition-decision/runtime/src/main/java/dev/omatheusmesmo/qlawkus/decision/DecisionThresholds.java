package dev.omatheusmesmo.qlawkus.decision;

/** The minimum yes score of each question, set per provider because their scores do not share a scale. */
record DecisionThresholds(double durableFact, double reusableProcedure, double achievement, double duplicate,
        double contradiction) {

    private static final double UNKNOWN_QUESTION = 0.5;

    static DecisionThresholds of(NvidiaDecisionConfig config) {
        return of(config, config.duplicateThreshold(), config.contradictionThreshold());
    }

    static DecisionThresholds of(OllamaDecisionConfig config) {
        return of(config, config.duplicateThreshold(), config.contradictionThreshold());
    }

    private static DecisionThresholds of(ExtractorThresholds config, double duplicate, double contradiction) {
        return new DecisionThresholds(config.durableFactThreshold(), config.reusableProcedureThreshold(),
                config.achievementThreshold(), duplicate, contradiction);
    }

    double forQuestion(String question) {
        return switch (question) {
            case "durable-fact" -> durableFact;
            case "reusable-procedure" -> reusableProcedure;
            case "achievement" -> achievement;
            case DecisionDuplicateJudge.QUESTION_ID -> duplicate;
            case DecisionContradictionJudge.QUESTION_ID -> contradiction;
            default -> UNKNOWN_QUESTION;
        };
    }
}
