package dev.gideonwhite1029.horizon.matter;

import com.google.common.collect.Iterables;
import dev.gideonwhite1029.horizon.HorizonConfig;
import net.minecraft.server.level.ServerLevel;

import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared secure-seed state and helpers.
 */
public class Globals {
    public static final int WORLD_SEED_LONGS = 16;
    public static final int WORLD_SEED_BITS = WORLD_SEED_LONGS * 64;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * Current world seed snapshot. Published atomically by {@link #setupGlobals(ServerLevel)};
     * exposed as a public field for compatibility with existing secure-seed patches.
     * Callers must not mutate the returned array.
     */
    public static volatile long[] worldSeed = new long[WORLD_SEED_LONGS];

    private static final ThreadLocal<Integer> DIMENSION = ThreadLocal.withInitial(() -> 0);

    public enum Salt {
        UNDEFINED,
        BASTION_FEATURE,
        WOODLAND_MANSION_FEATURE,
        MINESHAFT_FEATURE,
        BURIED_TREASURE_FEATURE,
        NETHER_FORTRESS_FEATURE,
        PILLAGER_OUTPOST_FEATURE,
        GEODE_FEATURE,
        NETHER_FOSSIL_FEATURE,
        OCEAN_MONUMENT_FEATURE,
        RUINED_PORTAL_FEATURE,
        POTENTIONAL_FEATURE,
        GENERATE_FEATURE,
        JIGSAW_PLACEMENT,
        STRONGHOLDS,
        POPULATION,
        DECORATION,
        SLIME_CHUNK,
        CARVER,
        MOB_SPAWN,
        CAPPED_PROCESSOR,
        DESERT_PYRAMID_FEATURE,
        NETHER_FOSSIL_PIECE,
        END_SPIKES,
        POOL_ALIAS,
        TRIAL_SPAWNER_LOOT,
        POTENT_SULFUR_GEYSER
    }

    public static void setupGlobals(ServerLevel world) {
        if (!HorizonConfig.secureSeed) {
            return;
        }

        long[] seed = world.getServer().getWorldGenSettings().options().featureSeed();
        if (seed == null || seed.length < WORLD_SEED_LONGS) {
            seed = createRandomWorldSeed();
        }
        long[] snapshot = new long[WORLD_SEED_LONGS];
        System.arraycopy(seed, 0, snapshot, 0, WORLD_SEED_LONGS);
        worldSeed = snapshot;

        int worldIndex = Iterables.indexOf(world.getServer().levelKeys(), it -> it == world.dimension());
        if (worldIndex == -1) {
            // If we are in world construction it may not have been added to the map yet.
            worldIndex = world.getServer().levelKeys().size();
        }
        DIMENSION.set(worldIndex);
    }

    static int getDimension() {
        return DIMENSION.get();
    }

    public static long[] createRandomWorldSeed() {
        long[] seed = new long[WORLD_SEED_LONGS];
        for (int i = 0; i < WORLD_SEED_LONGS; i++) {
            seed[i] = SECURE_RANDOM.nextLong();
        }
        return seed;
    }

    // 1024-bit string -> 16 * 64 long[]
    public static Optional<long[]> parseSeed(String seedStr) {
        if (seedStr == null || seedStr.isEmpty()) {
            return Optional.empty();
        }

        if (seedStr.length() != WORLD_SEED_BITS) {
            throw new IllegalArgumentException("Secure seed length must be " + WORLD_SEED_BITS + "-bit but found " + seedStr.length() + "-bit.");
        }
        if (!isBinaryString(seedStr)) {
            throw new IllegalArgumentException("Secure seed must contain only binary digits (0 or 1).");
        }

        long[] seed = new long[WORLD_SEED_LONGS];

        for (int i = 0; i < WORLD_SEED_LONGS; i++) {
            int start = i * 64;
            int end = start + 64;
            String seedSection = seedStr.substring(start, end);

            BigInteger seedInDecimal = new BigInteger(seedSection, 2);
            seed[i] = seedInDecimal.longValue();
        }

        return Optional.of(seed);
    }

    // 16 * 64 long[] -> 1024-bit string
    public static String seedToString(long[] seed) {
        Objects.requireNonNull(seed, "seed");
        StringBuilder sb = new StringBuilder(seed.length * 64);

        for (long longV : seed) {
            // Convert to 64-bit binary string per long, left-padding with zeros.
            String binaryStr = Long.toBinaryString(longV);
            if (binaryStr.length() < 64) {
                sb.append("0".repeat(64 - binaryStr.length()));
            }
            sb.append(binaryStr);
        }

        return sb.toString();
    }

    private static boolean isBinaryString(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '0' && c != '1') {
                return false;
            }
        }
        return true;
    }
}
