package dev.gideonwhite1029.horizon.region;

import com.mojang.logging.LogUtils;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * Utility for explicitly releasing direct {@link ByteBuffer} instances.
 */
public final class DirectBufferReleaser {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Method CLEANER_METHOD;
    private static final Object UNSAFE;

    static {
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            UNSAFE = theUnsafe.get(null);
            CLEANER_METHOD = unsafeClass.getMethod("invokeCleaner", ByteBuffer.class);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            throw new RuntimeException("Unsafe init failed", ex);
        }
    }

    private DirectBufferReleaser() {
        throw new AssertionError("No instances");
    }

    /**
     * Releases a direct buffer if it is direct.
     *
     * @param buffer the buffer to release
     * @return {@code true} if the buffer was direct and released, {@code false} otherwise
     */
    public static boolean clean(@NotNull ByteBuffer buffer) {
        if (!buffer.isDirect()) {
            return false;
        }
        try {
            CLEANER_METHOD.invoke(UNSAFE, buffer);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Failed to release direct buffer", e);
            return false;
        }
    }
}
