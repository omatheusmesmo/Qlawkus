package dev.omatheusmesmo.qlawkus.decision;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.decision.DecisionModel;
import dev.langchain4j.model.decision.request.DecisionRequest;
import dev.langchain4j.model.decision.request.TextInput;
import dev.langchain4j.model.decision.response.DecisionResponse;
import dev.omatheusmesmo.qlawkus.redaction.Redaction;

/** A decision model that judges the text with its sensitive values hidden. The questions are fixed and hold none. */
record RedactingDecisionModel(DecisionModel model, Redaction redaction) implements DecisionModel {

    @Override
    public DecisionResponse doDecide(DecisionRequest request) {
        if (!(request.input() instanceof TextInput input)) {
            throw new UnsupportedOperationException("Only text can be searched for values to hide");
        }
        return model.decide(request.toBuilder().input(TextInput.from(redaction.hide(input.text()))).build());
    }

    @Override
    public ModelProvider provider() {
        return model.provider();
    }

    @Override
    public String modelName() {
        return model.modelName();
    }
}
