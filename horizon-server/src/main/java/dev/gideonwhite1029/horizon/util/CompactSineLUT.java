package dev.gideonwhite1029.horizon.util;

import net.minecraft.util.Mth;

import java.util.Locale;

/**
 * A replacement for the sine angle lookup table used in {@link Mth}, both reducing the size of LUT and improving
 * the access patterns for common paired sin/cos operations.
 * <p>
 *  sin(-x) = -sin(x)
 *    ... to eliminate negative angles from the LUT.
 * <p>
 *  sin(x) = sin(pi/2 - x)
 *    ... to eliminate supplementary angles from the LUT.
 * <p>
 * Using these identities allows us to reduce the LUT from 64K entries (256 KB) to just 16K entries (64 KB), enabling
 * it to better fit into the CPU's caches at the expense of some cycles on the fast path. The implementation has been
 * tightly optimized to avoid branching where possible and to use very quick integer operations.
 * <p>
 * Generally speaking, reducing the size of a lookup table is always a good optimization, but since we need to spend
 * extra CPU cycles trying to maintain parity with vanilla, there is the potential risk that this implementation ends
 * up being slower than vanilla when the lookup table is able to be kept in cache memory.
 * <p>
 * Unlike other "fast math" implementations, the values returned by this class are *bit-for-bit identical* with those
 * from {@link Mth}. Validation is performed during runtime to ensure that the table is correct.
 *
 * @author coderbot16   Author of the original (and very clever) <a href="https://gitlab.com/coderbot16/i73/-/tree/master/i73-trig/src">implementation</a> in Rust
 * @author jellysquid3  Additional optimizations, port to Java
 */
public final class CompactSineLUT {
    private static final int TABLE_ENTRIES = 16384;
    private static final float SIN_SCALE = 10430.378f;
    private static final float COS_OFFSET = 16384.0f;
    private static final int ANGLE_MASK = 0xFFFF;
    private static final int[] SINE_TABLE_INT = new int[TABLE_ENTRIES + 1];
    private static final float SINE_TABLE_MIDPOINT;

    static {
        final float[] sineTable = Mth.SIN;
        // Copy the sine table, converting to raw int bits
        for (int i = 0; i < SINE_TABLE_INT.length; i++) {
            SINE_TABLE_INT[i] = Float.floatToRawIntBits(sineTable[i]);
        }

        SINE_TABLE_MIDPOINT = sineTable[sineTable.length / 2];

        // Test that the lookup table is correct during runtime
        for (int i = 0; i < sineTable.length; i++) {
            float expected = sineTable[i];
            float value = lookup(i);

            if (expected != value) {
                throw new IllegalArgumentException(String.format(Locale.ROOT,
                        "LUT error at index %d (expected: %s, found: %s)", i, expected, value));
            }
        }
    }

    private CompactSineLUT() {
    }

    // [VanillaCopy] MathHelper#sin(float)
    public static float sin(float f) {
        return lookup((int) (f * SIN_SCALE) & ANGLE_MASK);
    }

    // [VanillaCopy] MathHelper#cos(float)
    public static float cos(float f) {
        return lookup((int) (f * SIN_SCALE + COS_OFFSET) & ANGLE_MASK);
    }

    public static float lookup(int index) {
        // A special case... Is there some way to eliminate this?
        if (index == 32768) {
            return SINE_TABLE_MIDPOINT;
        }

        // Trigonometric identity: sin(-x) = -sin(x)
        // Given a domain of 0 <= x <= 2*pi, just negate the value if x > pi.
        // This allows the sin table size to be halved.
        int neg = (index & 0x8000) << 16;

        // All bits set if (pi/2 <= x), none set otherwise
        // Extracts the 15th bit from 'half'
        int mask = (index << 17) >> 31;

        // Trigonometric identity: sin(x) = sin(pi/2 - x)
        int pos = (0x8001 & mask) + (index ^ mask);

        // Wrap the position in the table. Moving this down to immediately before the array access
        // seems to help the Hotspot compiler optimize the bit math better.
        pos &= 0x7fff;

        // Fetch the corresponding value from the LUT and invert the sign bit as needed
        // This directly manipulate the sign bit on the float bits to simplify logic
        return Float.intBitsToFloat(SINE_TABLE_INT[pos] ^ neg);
    }
}
