package dev.omatheusmesmo.qlawkus.tool;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Puts the tools of a {@link QlawTool} bean in a kit, for tools that are used once in a while. With
 * {@code qlawkus.agent.toolkits.enabled} the model gets them only after it opens the kit. Beans of any module may
 * share one. It is not the group of the permission matrix, which says what a tool may do and not when it is offered.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Toolkit {

    /** The name the model opens the kit by, in lower case. */
    String name();

    /** What the tools of this bean do, in a few words: it is sent in every request. */
    String description();
}
