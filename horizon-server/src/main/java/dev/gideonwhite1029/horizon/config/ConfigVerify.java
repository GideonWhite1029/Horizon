package dev.gideonwhite1029.horizon.config;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Validates and converts configuration values.
 *
 * <p>{@link #check(Object, Object)} returns {@code null} when the value is
 * valid or a human-readable error message otherwise. Implementations must be
 * pure; side effects belong in {@link #runAfterLoader(Object)}.
 *
 * @param <E> the configuration value type
 */
public interface ConfigVerify<E> extends ConfigConvert<E> {

    /**
     * Validates a value.
     *
     * @param old   the previous value, which may be {@code null}
     * @param value the candidate value
     * @return {@code null} if valid, otherwise an error message
     */
    default String check(E old, E value) {
        return null;
    }

    /**
     * Returns tab-completion suggestions for this configuration option.
     *
     * @return an immutable list of suggested values
     */
    default List<String> valueSuggest() {
        return List.of("<value>");
    }

    /**
     * Applies side effects after the field has been assigned its validated
     * value.
     *
     * @param value the loaded value
     */
    default void runAfterLoader(E value) {
    }

    class BooleanConfigVerify implements ConfigVerify<Boolean> {

        @Override
        public Boolean convert(String value) {
            if (value == null) {
                throw new IllegalArgumentException("Boolean value cannot be null");
            }
            String normalized = value.trim();
            if ("true".equalsIgnoreCase(normalized)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(normalized)) {
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("Invalid boolean value: '" + value + "' (expected true or false)");
        }

        @Override
        public String check(Boolean old, Boolean value) {
            return value == null ? "Boolean value cannot be null" : null;
        }

        @Override
        public List<String> valueSuggest() {
            return List.of("false", "true");
        }
    }

    class IntConfigVerify implements ConfigVerify<Integer> {
        @Override
        public Integer convert(String value) {
            if (value == null) {
                throw new IllegalArgumentException("Integer value cannot be null");
            }
            return Integer.parseInt(value.trim());
        }

        @Override
        public String check(Integer old, Integer value) {
            return value == null ? "Integer value cannot be null" : null;
        }
    }

    class StringConfigVerify implements ConfigVerify<String> {
        @Override
        public String convert(String value) {
            if (value == null) {
                throw new IllegalArgumentException("String value cannot be null");
            }
            return value;
        }

        @Override
        public String check(String old, String value) {
            return value == null ? "String value cannot be null" : null;
        }
    }

    class DoubleConfigVerify implements ConfigVerify<Double> {
        @Override
        public Double convert(String value) {
            if (value == null) {
                throw new IllegalArgumentException("Double value cannot be null");
            }
            double parsed = Double.parseDouble(value.trim());
            if (!Double.isFinite(parsed)) {
                throw new IllegalArgumentException("Value must be a finite number: " + value);
            }
            return parsed;
        }

        @Override
        public String check(Double old, Double value) {
            if (value == null) {
                return "Double value cannot be null";
            }
            return Double.isFinite(value) ? null : "Value must be a finite number";
        }
    }

    class ListConfigVerify implements ConfigVerify<List<?>> {
        @Override
        public List<?> convert(String value) {
            if (value == null) {
                throw new IllegalArgumentException("List value cannot be null");
            }
            if (value.isBlank()) {
                return List.of();
            }
            return Arrays.stream(value.split(",", -1))
                    .map(String::trim)
                    .filter(part -> !part.isEmpty())
                    .toList();
        }

        @Override
        public String check(List<?> old, List<?> value) {
            return value == null ? "List value cannot be null" : null;
        }
    }

    abstract class EnumConfigVerify<E extends Enum<E>> implements ConfigVerify<E> {

        private final Class<E> enumClass;
        private final List<String> enumValues;

        @SuppressWarnings("unchecked")
        public EnumConfigVerify() {
            Type genericSuperclass = getClass().getGenericSuperclass();
            if (!(genericSuperclass instanceof ParameterizedType parameterizedType)) {
                throw new IllegalStateException(
                        getClass().getName() + " must directly extend EnumConfigVerify with a concrete enum type");
            }
            Type[] typeArguments = parameterizedType.getActualTypeArguments();
            if (typeArguments.length != 1 || !(typeArguments[0] instanceof Class<?> type) || !type.isEnum()) {
                throw new IllegalStateException("Unable to resolve enum type for " + getClass().getName());
            }
            this.enumClass = (Class<E>) type;
            List<String> values = new ArrayList<>();
            for (E constant : enumClass.getEnumConstants()) {
                values.add(constant.name().toLowerCase(Locale.ROOT));
            }
            this.enumValues = List.copyOf(values);
        }

        @Override
        public E convert(String value) {
            if (value == null) {
                throw new IllegalArgumentException("Enum value cannot be null");
            }
            return Enum.valueOf(enumClass, value.trim().toUpperCase(Locale.ROOT));
        }

        @Override
        public String check(E old, E value) {
            return value == null ? "Enum value cannot be null" : null;
        }

        @Override
        public List<String> valueSuggest() {
            return enumValues;
        }
    }
}
