package dev.gideonwhite1029.horizon.replay;

/**
 * Represents the options for recording in the Bukkit environment.
 *
 * <p>This is a mutable option holder for Bukkit API compatibility; callers
 * should configure a fresh instance before starting a recorder.
 */
public class BukkitRecorderOption {

    /**
     * Sentinel value indicating that the time of day should not be forced.
     */
    public static final int UNSET_DAY_TIME = -1;

    /**
     * The name of the server.
     */
    public String serverName = "Horizon";

    /**
     * The weather condition to force during recording.
     */
    public BukkitRecordWeather forceWeather = BukkitRecordWeather.NULL;

    /**
     * The time of day to force during recording.
     */
    public int forceDayTime = UNSET_DAY_TIME;

    /**
     * Whether to ignore chat during recording.
     */
    public boolean ignoreChat = false;

    /**
     * Represents the possible weather conditions for recording.
     */
    public enum BukkitRecordWeather {
        CLEAR,
        RAIN,
        THUNDER,
        /**
         * Do not force any weather condition.
         */
        NULL
    }
}
