package dev.omatheusmesmo.qlawkus.tool.access;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Says whether a {@code @Tool} can take data out to someone other than the owner. Without it a tool of class
 * {@link AccessClass#SEND} or {@link AccessClass#EXECUTE} can, and any other cannot, so use it only where that is wrong.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface ToolEgress {

    boolean value() default true;

    /** The arguments that take the data out: a call that gives none of them does not. Empty for every call. */
    String[] onlyWith() default {};
}
