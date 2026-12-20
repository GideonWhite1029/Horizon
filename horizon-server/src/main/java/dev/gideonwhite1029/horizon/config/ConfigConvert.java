package dev.gideonwhite1029.horizon.config;

/**
 * Converts textual configuration values into the typed value stored in a
 * config field.
 *
 * @param <E> the converted value type
 */
@FunctionalInterface
public interface ConfigConvert<E> {
    E convert(String value);
}
