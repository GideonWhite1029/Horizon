package dev.imanity.antixray.sdk;

import org.jetbrains.annotations.Nullable;

/**
 * Service locator for the optional AntiXray integration adapter.
 *
 * <p>The adapter reference is volatile, so reads and writes are safe across
 * threads and may be updated at runtime.
 */
public class AntiXraySDK {

    @Nullable
    private static volatile AntiXrayAdapter adapter;

    /**
     * Returns the currently registered AntiXray adapter.
     *
     * @return the adapter, or {@code null} if AntiXray is not available
     */
    @Nullable
    public static AntiXrayAdapter getAdapter() {
        return adapter;
    }

    /**
     * Registers or clears the AntiXray adapter.
     *
     * @param adapter the adapter to use, or {@code null} to disable integration
     */
    public static void setAdapter(@Nullable AntiXrayAdapter adapter) {
        AntiXraySDK.adapter = adapter;
    }
}
