package dev.omatheusmesmo.qlawkus.tool.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the {@code @Tool} that shows one thing in full before the agent acts on it. Looking changes nothing that is
 * stored: the build refuses the mark on a tool that is not {@link AccessClass#READ}, that can take data out or that writes
 * what a later turn follows, and a test calls every view and compares the files before and after.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ViewOf {

    /** What it shows, such as {@code skill}. */
    String value();
}
