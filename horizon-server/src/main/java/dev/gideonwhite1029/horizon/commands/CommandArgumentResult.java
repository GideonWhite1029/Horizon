package dev.gideonwhite1029.horizon.commands;

import net.minecraft.core.BlockPos;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Sequentially reads parsed command argument values from a result list.
 */
public class CommandArgumentResult {

    private final List<Object> result;

    public CommandArgumentResult(List<Object> result) {
        this.result = new ArrayList<>(result);
    }

    public Integer readInt(int def) {
        return Objects.requireNonNullElse(read(Integer.class), def);
    }

    public Double readDouble(double def) {
        return Objects.requireNonNullElse(read(Double.class), def);
    }

    public String readString(String def) {
        return Objects.requireNonNullElse(read(String.class), def);
    }

    @Nullable
    public BlockPos readPos() {
        Integer x = read(Integer.class);
        Integer y = read(Integer.class);
        Integer z = read(Integer.class);
        if (x == null || y == null || z == null) {
            return null;
        }
        return new BlockPos(x, y, z);
    }

    @Nullable
    public Vector readVector() {
        Double x = read(Double.class);
        Double y = read(Double.class);
        Double z = read(Double.class);
        if (x == null || y == null || z == null) {
            return null;
        }
        return new Vector(x, y, z);
    }

    /**
     * Reads the next value if it matches the requested type.
     *
     * @param tClass the expected value type
     * @param <T>    the value type
     * @return the value, or {@code null} if the list is empty or the next entry has another type
     */
    @Nullable
    public <T> T read(Class<T> tClass) {
        if (result.isEmpty()) {
            return null;
        }

        Object obj = result.get(0);
        if (!tClass.isInstance(obj)) {
            return null;
        }
        result.remove(0);
        return tClass.cast(obj);
    }

}
