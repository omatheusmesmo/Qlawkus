package dev.omatheusmesmo.qlawkus.tool.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code @Tool} that writes a text a later turn follows, such as a scheduled task or the owner profile. The
 * later turn cannot tell that the text came from a page, so the owner sees it first when the turn has read one.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface OutlivesTheTurn {
}
