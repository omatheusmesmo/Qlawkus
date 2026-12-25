package dev.omatheusmesmo.qlawkus.cognition;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.ConfigProvider;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import io.quarkus.logging.Log;

/**
 * Asks for the reply of this turn to be spoken. It is offered only with speech on: with it off the definition would
 * cost tokens in every request for a tool that can only refuse.
 */
@QlawTool
@ApplicationScoped
public class RespondWithVoiceTool implements ConditionalTool {

    private final VoiceResponsePreference preference;

    @Inject
    public RespondWithVoiceTool(VoiceResponsePreference preference) {
        this.preference = preference;
    }

    @Override
    public boolean isUsable() {
        return ConfigProvider.getConfig().getOptionalValue("qlawkus.messaging.tts.enabled", Boolean.class).orElse(false);
    }

    @ToolAccess(AccessClass.READ)
    @Tool("""
            Deliver this reply as a voice message. You MUST CALL it, not mention it, whenever the user asks for audio, \
            voice or spoken output in any language: "send audio", "reply by voice", "manda audio", "responde por voz". \
            Then write your reply normally as text: it is synthesized and sent as audio.""")
    public String respondWithVoice(
            @P("ISO 639-1 language code of the reply you are writing, e.g. \"pt\" or \"en\"") String language) {
        if (!isUsable()) {
            Log.warn("RespondWithVoiceTool: called but TTS is disabled, ignoring voice request");
            return "Voice replies are currently unavailable. Reply as text instead and let the user know.";
        }
        preference.request(language);
        Log.infof("RespondWithVoiceTool: voice response requested language=%s", language);
        return "Your reply will be delivered as a voice message in " + language + ".";
    }
}
