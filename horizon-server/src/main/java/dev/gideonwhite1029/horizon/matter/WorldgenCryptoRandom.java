package dev.gideonwhite1029.horizon.matter;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * Worldgen random source backed by the secure-seed BLAKE3-inspired hash.
 */
public class WorldgenCryptoRandom extends WorldgenRandom {
    private static final int BITS_PER_WORD = Long.SIZE;
    private static final int WORD_SHIFT = 6; // log2(BITS_PER_WORD)
    private static final int BIT_MASK = BITS_PER_WORD - 1;
    private static final int MAX_RANDOM_BIT_INDEX = BITS_PER_WORD * 8;
    private static final long FEATURE_SEED_INDEX_MULTIPLIER = 10_000L;

    private static final long[] HASHED_ZERO_SEED = Hashing.hashWorldSeed(new long[Globals.WORLD_SEED_LONGS]);
    private static final ThreadLocal<long[]> LAST_SEEN_WORLD_SEED = ThreadLocal.withInitial(() -> new long[Globals.WORLD_SEED_LONGS]);
    private static final ThreadLocal<long[]> HASHED_WORLD_SEED = ThreadLocal.withInitial(() -> HASHED_ZERO_SEED);

    private final long[] worldSeed = new long[Globals.WORLD_SEED_LONGS];
    private final long[] randomBits = new long[8];
    private int randomBitIndex;
    private long counter;
    private final long[] message = new long[16];
    private final long[] cachedInternalState = new long[16];

    public WorldgenCryptoRandom(int x, int z, Globals.Salt typeSalt, long salt) {
        super(new LegacyRandomSource(0L));
        if (typeSalt != null) {
            this.setSecureSeed(x, z, typeSalt, salt);
        }
    }

    public void setSecureSeed(int x, int z, Globals.Salt typeSalt, long salt) {
        Objects.requireNonNull(typeSalt, "typeSalt");
        final long[] currentWorldSeed = Globals.worldSeed;
        System.arraycopy(currentWorldSeed, 0, this.worldSeed, 0, Globals.WORLD_SEED_LONGS);

        // Compact message packing.
        message[0] = ((long) x << 32) | (z & 0xFFFFFFFFL);
        message[1] = ((long) Globals.getDimension() << 32) | (salt & 0xFFFFFFFFL);
        message[2] = typeSalt.ordinal();
        counter = 0;
        message[3] = 0;

        randomBitIndex = MAX_RANDOM_BIT_INDEX; // Force refresh on first use
    }

    private long[] getHashedWorldSeed() {
        if (!Arrays.equals(worldSeed, LAST_SEEN_WORLD_SEED.get())) {
            HASHED_WORLD_SEED.set(Hashing.hashWorldSeed(worldSeed));
            System.arraycopy(worldSeed, 0, LAST_SEEN_WORLD_SEED.get(), 0, Globals.WORLD_SEED_LONGS);
        }
        return HASHED_WORLD_SEED.get();
    }

    private void moreRandomBits() {
        message[3] = counter++;
        System.arraycopy(getHashedWorldSeed(), 0, randomBits, 0, 8);
        Hashing.hash(message, randomBits, cachedInternalState, 64, true);
    }

    private long getBits(int count) {
        if (count <= 0) {
            return 0L;
        }
        if (randomBitIndex >= MAX_RANDOM_BIT_INDEX) {
            moreRandomBits();
            randomBitIndex = 0;
        }

        final int wordIndex = randomBitIndex >>> WORD_SHIFT;
        final int bitOffset = randomBitIndex & BIT_MASK;
        final int bitsFromFirst = Math.min(count, BITS_PER_WORD - bitOffset);
        final long firstMask = bitsFromFirst == BITS_PER_WORD ? -1L : (1L << bitsFromFirst) - 1L;
        long result = (randomBits[wordIndex] >>> bitOffset) & firstMask;
        randomBitIndex += bitsFromFirst;

        final int bitsFromSecond = count - bitsFromFirst;
        if (bitsFromSecond <= 0) {
            return result;
        }

        if (randomBitIndex >= MAX_RANDOM_BIT_INDEX) {
            moreRandomBits();
            randomBitIndex = 0;
        }

        final int nextWordIndex = randomBitIndex >>> WORD_SHIFT;
        final int nextBitOffset = randomBitIndex & BIT_MASK;
        final long secondMask = bitsFromSecond == BITS_PER_WORD ? -1L : (1L << bitsFromSecond) - 1L;
        result |= ((randomBits[nextWordIndex] >>> nextBitOffset) & secondMask) << bitsFromFirst;
        randomBitIndex += bitsFromSecond;

        return result;
    }

    @Override
    public @NotNull RandomSource fork() {
        final long childSeed = this.nextLong();
        final WorldgenCryptoRandom fork = new WorldgenCryptoRandom(0, 0, null, 0);
        System.arraycopy(this.worldSeed, 0, fork.worldSeed, 0, Globals.WORLD_SEED_LONGS);
        System.arraycopy(this.message, 0, fork.message, 0, this.message.length);
        fork.message[4] ^= childSeed;
        fork.counter = this.counter;
        fork.randomBitIndex = MAX_RANDOM_BIT_INDEX;
        return fork;
    }

    @Override
    public int next(int bits) {
        return (int) getBits(bits);
    }

    @Override
    public void consumeCount(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must be non-negative: " + count);
        }
        if (count == 0) {
            return;
        }
        final long newIndex = (long) randomBitIndex + count;
        if (newIndex < MAX_RANDOM_BIT_INDEX) {
            randomBitIndex = (int) newIndex;
            return;
        }
        final long fullBlocks = newIndex / MAX_RANDOM_BIT_INDEX;
        // counter is the id of the block to load next, i.e. currentBlockId + 1.
        final long targetBlock = (counter - 1) + fullBlocks;
        counter = targetBlock;
        moreRandomBits();
        randomBitIndex = (int) (newIndex % MAX_RANDOM_BIT_INDEX);
    }

    @Override
    public int nextInt(int bound) {
        if (bound <= 0) {
            throw new IllegalArgumentException("bound must be positive: " + bound);
        }
        if ((bound & (bound - 1)) == 0) { // power of 2
            return (int) ((bound * getBits(31)) >> 31);
        }

        int bits, result;
        do {
            bits = (int) getBits(31);
            result = bits % bound;
        } while (bits - result + (bound - 1) < 0);

        return result;
    }

    @Override
    public long nextLong() {
        return getBits(64);
    }

    @Override
    public double nextDouble() {
        return getBits(53) * 0x1.0p-53;
    }

    @Override
    public long setDecorationSeed(long ignoredWorldSeed, int blockX, int blockZ) {
        // The vanilla seed parameter is ignored because secure-seed uses the configured global seed.
        setSecureSeed(blockX, blockZ, Globals.Salt.POPULATION, 0);
        return ((long) blockX << 32) | (blockZ & 0xFFFFFFFFL);
    }

    @Override
    public void setFeatureSeed(long populationSeed, int index, int step) {
        setSecureSeed((int) (populationSeed >> 32), (int) populationSeed,
                Globals.Salt.DECORATION, index + FEATURE_SEED_INDEX_MULTIPLIER * step);
    }

    public static RandomSource seedSlimeChunk(int chunkX, int chunkZ) {
        return new WorldgenCryptoRandom(chunkX, chunkZ, Globals.Salt.SLIME_CHUNK, 0);
    }
}
