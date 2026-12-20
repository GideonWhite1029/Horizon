package dev.gideonwhite1029.horizon.config;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a static Horizon configuration field backed by a YAML path under
 * {@code settings.<category>.<name>}.
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface GlobalConfig {
    String name();

    String[] category();

    boolean lock() default false;

    Class<? extends ConfigVerify<?>> verify() default ConfigVerify.BooleanConfigVerify.class;

    String[] comment() default {};
}
