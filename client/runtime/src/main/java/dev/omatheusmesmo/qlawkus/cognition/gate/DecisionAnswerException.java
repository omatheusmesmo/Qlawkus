package dev.omatheusmesmo.qlawkus.cognition.gate;

/** A classifier answer that cannot be interpreted as a yes/no probability distribution, independent of provider. */
public final class DecisionAnswerException extends IllegalStateException {

    public DecisionAnswerException(String model, String firstToken, String reason) {
        super("Decision model response " + reason + "; model=" + safe(model, 100)
                + ", first token=" + safe(firstToken, 20));
    }

    private static String safe(String value, int limit) {
        if (value == null || value.isEmpty()) {
            return "<none>";
        }
        StringBuilder result = new StringBuilder();
        value.codePoints().filter(codePoint -> !Character.isISOControl(codePoint))
                .limit(limit).forEach(result::appendCodePoint);
        return result.isEmpty() ? "<none>" : result.toString();
    }
}
