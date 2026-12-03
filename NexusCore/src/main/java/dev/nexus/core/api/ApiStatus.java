package dev.nexus.core.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Stability markers for NexusCore classes that other plugins use.
 * <ul>
 *   <li>{@link Stable}: kept compatible for the whole major version. Methods may be added, never removed or changed.</li>
 *   <li>{@link Experimental}: new and usable, but may still change in a minor release. Say so if you depend on it.</li>
 *   <li>{@link Internal}: public only because Nexus plugins share it. Don't use it from other plugins.</li>
 * </ul>
 * Anything without a marker is treated as {@link Internal}.
 *
 * @since 2.0
 */
public final class ApiStatus {

    private ApiStatus() {
    }

    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
    public @interface Stable {
        /** The Nexus version this became stable in. */
        String since() default "1.0";
    }

    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
    public @interface Experimental {
        String since() default "2.0";
    }

    @Documented
    @Retention(RetentionPolicy.CLASS)
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
    public @interface Internal {
    }
}
