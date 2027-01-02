package dev.thorfiles;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a test: a method without parameters in a class whose name ends with "Test". Each test gets a new object of
 * its class. It fails when it throws, or when it takes longer than its seconds.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Test {
    int seconds() default 60;
}
