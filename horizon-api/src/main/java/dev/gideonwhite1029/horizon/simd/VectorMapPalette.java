package dev.gideonwhite1029.horizon.simd;

import java.awt.Color;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorSpecies;
import org.bukkit.map.MapPalette;

/**
 * SIMD implementation of map palette color matching.
 *
 * <p>Original implementation from Pufferfish (GPL-3.0).
 */
@Deprecated
public final class VectorMapPalette {

    private static final VectorSpecies<Integer> I_SPEC = IntVector.SPECIES_PREFERRED;
    private static final VectorSpecies<Float> F_SPEC = FloatVector.SPECIES_PREFERRED;

    private VectorMapPalette() {
    }

    /**
     * Matches each ARGB pixel to the closest map palette index using the vector API.
     *
     * @param in ARGB pixel values
     * @param out palette indices
     */
    @Deprecated
    public static void matchColorVectorized(final int[] in, final byte[] out) {
        final int speciesLength = I_SPEC.length();
        int i;
        for (i = 0; i <= in.length - speciesLength; i += speciesLength) {
            final float[] redsArr = new float[speciesLength];
            final float[] bluesArr = new float[speciesLength];
            final float[] greensArr = new float[speciesLength];
            final int[] alphasArr = new int[speciesLength];

            for (int j = 0; j < speciesLength; j++) {
                final int pixel = in[i + j];
                alphasArr[j] = (pixel >> 24) & 0xFF;
                redsArr[j] = (pixel >> 16) & 0xFF;
                greensArr[j] = (pixel >> 8) & 0xFF;
                bluesArr[j] = pixel & 0xFF;
            }

            final IntVector alphas = IntVector.fromArray(I_SPEC, alphasArr, 0);
            final FloatVector reds = FloatVector.fromArray(F_SPEC, redsArr, 0);
            final FloatVector greens = FloatVector.fromArray(F_SPEC, greensArr, 0);
            final FloatVector blues = FloatVector.fromArray(F_SPEC, bluesArr, 0);
            IntVector resultIndex = IntVector.zero(I_SPEC);
            final VectorMask<Integer> modificationMask = VectorMask.fromLong(I_SPEC, 0xFFFFFFFFL)
                .and(alphas.lt(128).not());

            FloatVector bestDistances = FloatVector.broadcast(F_SPEC, Float.MAX_VALUE);

            for (int c = 4; c < MapPalette.colors.length; c++) {
                // Using 32-bit floats here is 2x faster; the visual difference is negligible.
                final FloatVector compReds = FloatVector.broadcast(F_SPEC, MapPalette.colors[c].getRed());
                final FloatVector compGreens = FloatVector.broadcast(F_SPEC, MapPalette.colors[c].getGreen());
                final FloatVector compBlues = FloatVector.broadcast(F_SPEC, MapPalette.colors[c].getBlue());

                final FloatVector rMean = reds.add(compReds).div(2.0F);
                final FloatVector rDiff = reds.sub(compReds);
                final FloatVector gDiff = greens.sub(compGreens);
                final FloatVector bDiff = blues.sub(compBlues);

                final FloatVector weightR = rMean.div(256.0F).add(2.0F);
                final FloatVector weightG = FloatVector.broadcast(F_SPEC, 4.0F);
                final FloatVector weightB = FloatVector.broadcast(F_SPEC, 255.0F).sub(rMean).div(256.0F).add(2.0F);

                final FloatVector distance = weightR.mul(rDiff).mul(rDiff)
                    .add(weightG.mul(gDiff).mul(gDiff))
                    .add(weightB.mul(bDiff).mul(bDiff));

                final VectorMask<Float> bestDistanceMask = distance.lt(bestDistances);
                bestDistances = bestDistances.blend(distance, bestDistanceMask);

                resultIndex = resultIndex.blend(c, bestDistanceMask.cast(I_SPEC).and(modificationMask));
            }

            for (int j = 0; j < speciesLength; j++) {
                final int index = resultIndex.lane(j);
                out[i + j] = (byte) (index < 128 ? index : -129 + (index - 127));
            }
        }

        for (; i < in.length; i++) {
            out[i] = MapPalette.matchColor(new Color(in[i], true));
        }
    }
}
