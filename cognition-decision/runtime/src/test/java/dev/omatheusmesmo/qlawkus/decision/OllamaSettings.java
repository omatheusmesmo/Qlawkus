package dev.omatheusmesmo.qlawkus.decision;

record OllamaSettings(boolean enabled, double durableFactThreshold, double duplicateThreshold)
        implements
            OllamaDecisionConfig {

    static OllamaSettings off() {
        return new OllamaSettings(false, 0.5, 0.75);
    }

    static OllamaSettings on(double durableFactThreshold, double duplicateThreshold) {
        return new OllamaSettings(true, durableFactThreshold, duplicateThreshold);
    }

    @Override
    public String model() {
        return "local-fixture";
    }

    @Override
    public double reusableProcedureThreshold() {
        return 0.5;
    }

    @Override
    public double achievementThreshold() {
        return 0.5;
    }

    @Override
    public double contradictionThreshold() {
        return 0.8;
    }
}
