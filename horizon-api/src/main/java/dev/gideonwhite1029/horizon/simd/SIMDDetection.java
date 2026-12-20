package dev.gideonwhite1029.horizon.simd;

/**
 * Result holder and entry point for optional SIMD support detection.
 */
public class SIMDDetection {

    private static final System.Logger LOGGER = System.getLogger(SIMDDetection.class.getName());

    private static volatile boolean isInitialized = false;
    static volatile int intVectorBitSize;
    static volatile int floatVectorBitSize;
    static volatile int intElementSize;
    static volatile int floatElementSize;
    static volatile boolean supportingJavaVersion;
    static volatile boolean testRunStarted;
    static volatile boolean testRunCompleted;
    static volatile boolean unsupportingLaneSize;
    static volatile boolean isEnabled;

    @SuppressWarnings("deprecation")
    public static void initialize() {
        try {
            SIMDChecker.initialize();
        } catch (Throwable failure) {
            // SIMD is an optional optimization; initialization failures disable it.
            LOGGER.log(System.Logger.Level.DEBUG, "SIMD initialization failed; SIMD disabled", failure);
        }
    }

    static void setInitialized() {
        isInitialized = true;
    }

    public static boolean isInitialized() {
        return isInitialized;
    }

    public static int intVectorBitSize() {
        return intVectorBitSize;
    }

    public static int floatVectorBitSize() {
        return floatVectorBitSize;
    }

    public static int intElementSize() {
        return intElementSize;
    }

    public static int floatElementSize() {
        return floatElementSize;
    }

    public static boolean supportingJavaVersion() {
        return supportingJavaVersion;
    }

    public static boolean testRunCompleted() {
        return testRunCompleted;
    }

    public static boolean unsupportingLaneSize() {
        return unsupportingLaneSize;
    }

    public static boolean isEnabled() {
        return isEnabled;
    }

    public static int getJavaVersion() {
        return Runtime.version().feature();
    }

}
