package dev.gideonwhite1029.horizon.commands;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Parses a raw command argument into a typed value.
 *
 * @param <E> the parsed value type
 */
public abstract class CommandArgumentType<E> {

    public static final CommandArgumentType<Integer> INTEGER = new CommandArgumentType<>() {
        @Override
        public @Nullable Integer parse(@NotNull String arg) {
            try {
                return Integer.parseInt(arg);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    };

    public static final CommandArgumentType<Double> DOUBLE = new CommandArgumentType<>() {
        @Override
        public @Nullable Double parse(@NotNull String arg) {
            try {
                return Double.parseDouble(arg);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    };

    public static final CommandArgumentType<String> STRING = new CommandArgumentType<>() {
        @Override
        public String parse(@NotNull String arg) {
            return arg;
        }
    };

    /**
     * Parses an argument.
     *
     * @param arg the raw argument text
     * @return the parsed value, or {@code null} if the argument is invalid
     */
    @Nullable
    public abstract E parse(@NotNull String arg);
}
