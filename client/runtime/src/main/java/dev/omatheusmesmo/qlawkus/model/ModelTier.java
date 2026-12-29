package dev.omatheusmesmo.qlawkus.model;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import jakarta.inject.Qualifier;

/**
 * One tier of the chat model: {@code primary}, {@code secondary} or {@code fallback}. Inject a tier with this and not with
 * {@code @ModelName}, which gives the bare provider: it gets the real values even while {@code qlawkus.redaction} is on.
 * The build refuses the bare one outside {@link dev.omatheusmesmo.qlawkus.redaction.ModelTiers}.
 */
@Qualifier
@Retention(RUNTIME)
@Target({ FIELD, METHOD, PARAMETER, TYPE })
public @interface ModelTier {

    String value();
}
