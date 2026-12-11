package com.example.payment.bloomfilter;

import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Thread-safe Bloom Filter backed by a {@link BitSet} using Kirsch-Mitzenmacher double hashing.
 *
 * <p>Guarantees zero false negatives for inserted elements while allowing a bounded false-positive
 * rate depending on {@code bitArraySize}, {@code numberOfHashFunctions}, and element count.
 */
public class BloomFilter {

    private static final int FNV1A_32_OFFSET_BASIS = 0x811c9dc5;
    private static final int FNV1A_32_PRIME = 0x01000193;
    private static final int MURMUR_SEED = 0x9e3779b9;

    private final BitSet bits;
    private final int bitArraySize;
    private final int numberOfHashFunctions;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private long insertionCount;

    /**
     * Creates a Bloom Filter with the given bit array size and hash function count.
     *
     * @param bitArraySize number of bits in the underlying bit array (must be {@code > 0})
     * @param numberOfHashFunctions number of hash positions generated per value (must be {@code > 0})
     */
    public BloomFilter(int bitArraySize, int numberOfHashFunctions) {
        if (bitArraySize <= 0) {
            throw new IllegalArgumentException("bitArraySize must be greater than zero");
        }
        if (numberOfHashFunctions <= 0) {
            throw new IllegalArgumentException("numberOfHashFunctions must be greater than zero");
        }
        this.bitArraySize = bitArraySize;
        this.numberOfHashFunctions = numberOfHashFunctions;
        this.bits = new BitSet(bitArraySize);
    }

    /**
     * Creates a Bloom Filter sized optimally for the expected element count and false-positive rate.
     */
    public static BloomFilter createOptimal(long expectedElements, double falsePositiveProbability) {
        int optimalBits = calculateOptimalBitArraySize(expectedElements, falsePositiveProbability);
        int optimalHashes = calculateOptimalHashFunctions(optimalBits, expectedElements);
        return new BloomFilter(optimalBits, optimalHashes);
    }

    /**
     * Calculates optimal bit array size {@code m = -(n * ln(p)) / (ln(2)^2)}.
     */
    public static int calculateOptimalBitArraySize(long expectedElements, double falsePositiveProbability) {
        if (expectedElements <= 0) {
            throw new IllegalArgumentException("expectedElements must be greater than zero");
        }
        if (falsePositiveProbability <= 0.0 || falsePositiveProbability >= 1.0) {
            throw new IllegalArgumentException("falsePositiveProbability must be between 0 and 1 (exclusive)");
        }
        double ln2 = Math.log(2.0);
        double bitsNeeded = Math.ceil(-(expectedElements * Math.log(falsePositiveProbability)) / (ln2 * ln2));
        if (bitsNeeded > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Required bit array size exceeds Integer.MAX_VALUE: " + bitsNeeded);
        }
        return Math.max(1, (int) bitsNeeded);
    }

    /**
     * Calculates optimal number of hash functions {@code k = (m / n) * ln(2)}.
     */
    public static int calculateOptimalHashFunctions(long bitArraySize, long expectedElements) {
        if (bitArraySize <= 0) {
            throw new IllegalArgumentException("bitArraySize must be greater than zero");
        }
        if (expectedElements <= 0) {
            throw new IllegalArgumentException("expectedElements must be greater than zero");
        }
        long k = Math.round(((double) bitArraySize / expectedElements) * Math.log(2.0));
        return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, k));
    }

    /**
     * Inserts a non-null, non-empty value into the Bloom Filter.
     *
     * @param value value to insert
     * @throws IllegalArgumentException if {@code value} is null or empty
     */
    public void add(String value) {
        validate(value);
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        long h1 = hash1(bytes) & 0xffff_ffffL;
        // Force h2 to be non-zero and odd so double hashing never degenerates into a single probe.
        long h2 = (hash2(bytes) & 0xffff_ffffL) | 1L;

        lock.writeLock().lock();
        try {
            for (int i = 0; i < numberOfHashFunctions; i++) {
                bits.set(computeBitIndex(h1, h2, i));
            }
            insertionCount++;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Tests whether {@code value} might be in the set.
     *
     * @param value value to test; {@code null} and empty strings return {@code false}
     * @return {@code false} if definitely absent; {@code true} if probably present
     */
    public boolean mightContain(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        long h1 = hash1(bytes) & 0xffff_ffffL;
        long h2 = (hash2(bytes) & 0xffff_ffffL) | 1L;

        lock.readLock().lock();
        try {
            for (int i = 0; i < numberOfHashFunctions; i++) {
                if (!bits.get(computeBitIndex(h1, h2, i))) {
                    return false;
                }
            }
            return true;
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Clears all bits and resets the insertion counter.
     */
    public void clear() {
        lock.writeLock().lock();
        try {
            bits.clear();
            insertionCount = 0L;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public int getBitArraySize() {
        return bitArraySize;
    }

    public int getNumberOfHashFunctions() {
        return numberOfHashFunctions;
    }

    public long getInsertionCount() {
        lock.readLock().lock();
        try {
            return insertionCount;
        } finally {
            lock.readLock().unlock();
        }
    }

    public int getSetBitCount() {
        lock.readLock().lock();
        try {
            return bits.cardinality();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Returns the approximate memory footprint of the bit array backing storage in bytes.
     */
    public long getEstimatedBitArrayMemoryBytes() {
        return ((bitArraySize + 63L) / 64L) * Long.BYTES;
    }

    /**
     * Estimates the current false-positive probability based on the fraction of set bits: (setBits / m)^k.
     */
    public double estimateCurrentFalsePositiveProbability() {
        double fillRatio = (double) getSetBitCount() / bitArraySize;
        return Math.pow(fillRatio, numberOfHashFunctions);
    }

    private void validate(String value) {
        if (value == null) {
            throw new IllegalArgumentException("value must not be null");
        }
        if (value.isEmpty()) {
            throw new IllegalArgumentException("value must not be empty");
        }
    }

    private int computeBitIndex(long h1, long h2, int iteration) {
        long combined = h1 + (long) iteration * h2;
        return (int) Math.floorMod(combined, bitArraySize);
    }

    /**
     * 32-bit FNV-1a hash function.
     */
    private int hash1(byte[] bytes) {
        int hash = FNV1A_32_OFFSET_BASIS;
        for (byte b : bytes) {
            hash ^= (b & 0xff);
            hash *= FNV1A_32_PRIME;
        }
        return hash;
    }

    /**
     * 32-bit Murmur-inspired mixing hash with fmix32 avalanche finalizer.
     */
    private int hash2(byte[] bytes) {
        int hash = MURMUR_SEED ^ bytes.length;
        for (byte b : bytes) {
            int k = b & 0xff;
            k *= 0xcc9e2d51;
            k = Integer.rotateLeft(k, 15);
            k *= 0x1b873593;
            hash ^= k;
            hash = Integer.rotateLeft(hash, 13);
            hash = hash * 5 + 0xe6546b64;
        }
        hash ^= bytes.length;
        hash ^= hash >>> 16;
        hash *= 0x85ebca6b;
        hash ^= hash >>> 13;
        hash *= 0xc2b2ae35;
        hash ^= hash >>> 16;
        return hash;
    }
}
