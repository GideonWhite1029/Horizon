package dev.gideonwhite1029.horizon.simd;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorSpecies;

/**
 * Performs the actual optional SIMD capability probe.
 *
 * <p>Kept in a separate class so the incubator vector API is only linked when
 * the runtime supports it.
 *
 * @deprecated Internal implementation detail; use {@link SIMDDetection#initialize()}.
 */
@Deprecated
public class SIMDChecker {

    private static final System.Logger LOGGER = System.getLogger(SIMDChecker.class.getName());
    private static final int MINIMUM_SUPPORTED_JAVA = 17;

    public static synchronized void initialize() {
        if (SIMDDetection.isInitialized()) {
            return;
        }
        try {
            int javaVersion = SIMDDetection.getJavaVersion();
            if (javaVersion < MINIMUM_SUPPORTED_JAVA) {
                return;
            }
            SIMDDetection.supportingJavaVersion = true;
            SIMDDetection.testRunStarted = true;

            VectorSpecies<Integer> integerSpecies = IntVector.SPECIES_PREFERRED;
            VectorSpecies<Float> floatSpecies = FloatVector.SPECIES_PREFERRED;

            SIMDDetection.intVectorBitSize = integerSpecies.vectorBitSize();
            SIMDDetection.floatVectorBitSize = floatSpecies.vectorBitSize();

            SIMDDetection.intElementSize = integerSpecies.elementSize();
            SIMDDetection.floatElementSize = floatSpecies.elementSize();

            SIMDDetection.testRunCompleted = true;

            int integerLanes = integerSpecies.vectorBitSize() / integerSpecies.elementSize();
            int floatLanes = floatSpecies.vectorBitSize() / floatSpecies.elementSize();
            if (integerLanes < 2 || floatLanes < 2) {
                SIMDDetection.unsupportingLaneSize = true;
                return;
            }

            SIMDDetection.isEnabled = true;
        } catch (Throwable failure) {
            // Detection is best-effort; any failure simply leaves SIMD disabled.
            LOGGER.log(System.Logger.Level.DEBUG, "SIMD detection failed; SIMD disabled", failure);
        } finally {
            SIMDDetection.setInitialized();
        }
    }

}
