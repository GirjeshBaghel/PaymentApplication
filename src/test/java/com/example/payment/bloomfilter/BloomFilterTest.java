
package com.example.payment.bloomfilter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class BloomFilterTest {

    @Test
    void addsAndDetectsTransactionId() {
        BloomFilter bloomFilter = new BloomFilter(1000, 7);

        bloomFilter.add("TXN10001");

        assertTrue(bloomFilter.mightContain("TXN10001"));
    }

    @Test
    void returnsFalseForAbsentTransactionId() {
        BloomFilter bloomFilter = new BloomFilter(1000, 7);

        bloomFilter.add("TXN10001");

        assertFalse(bloomFilter.mightContain("TXN99999"));
    }

    @Test
    void returnsFalseForUnknownTransactionOnEmptyFilter() {
        BloomFilter bloomFilter = new BloomFilter(1000, 7);

        assertFalse(bloomFilter.mightContain("UNKNOWN-TXN"));
    }

    @Test
    void handlesDuplicateInsertionsWithoutUnexpectedBehavior() {
        BloomFilter bloomFilter = new BloomFilter(1000, 7);

        bloomFilter.add("TXN10001");

        int bitsAfterFirstInsert = bloomFilter.getSetBitCount();

        bloomFilter.add("TXN10001");
        bloomFilter.add("TXN10001");

        assertTrue(bloomFilter.mightContain("TXN10001"));
        assertEquals(bitsAfterFirstInsert, bloomFilter.getSetBitCount());
    }

    @Test
    void handlesNullAndEmptyInputsAppropriately() {
        BloomFilter bloomFilter = new BloomFilter(1000, 7);

        assertFalse(bloomFilter.mightContain(null));
        assertFalse(bloomFilter.mightContain(""));

        assertThrows(
                IllegalArgumentException.class,
                () -> bloomFilter.add(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> bloomFilter.add("")
        );
    }

    @Test
    void detectsAllInsertedMultipleTransactions() {
        BloomFilter bloomFilter = BloomFilter.createOptimal(1000, 0.01);

        for (int i = 0; i < 1000; i++) {
            bloomFilter.add("TXN-" + i);
        }

        for (int i = 0; i < 1000; i++) {
            assertTrue(
                    bloomFilter.mightContain("TXN-" + i),
                    "Missing TXN-" + i
            );
        }
    }

    @Test
    void demonstratesFalsePositiveScenario() {
        // A one-bit filter guarantees a false positive
        // for any two non-empty values.
        BloomFilter bloomFilter = new BloomFilter(1, 1);

        bloomFilter.add("INSERTED-TXN");

        assertTrue(bloomFilter.mightContain("ABSENT-TXN"));
    }

    @Test
    void calculatesOptimalParametersForOneMillionAtOnePercent() {
        int optimalBits =
                BloomFilter.calculateOptimalBitArraySize(
                        1_000_000L, 0.01
                );

        int optimalHashes =
                BloomFilter.calculateOptimalHashFunctions(
                        optimalBits, 1_000_000L
                );

        assertEquals(9_585_059, optimalBits);
        assertEquals(7, optimalHashes);
    }

    @Test
    void rejectsInvalidConfigurationParameters() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new BloomFilter(0, 7)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new BloomFilter(-10, 7)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new BloomFilter(100, 0)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new BloomFilter(100, -1)
        );
    }

    @Test
    void supportsConcurrentReadsAndWritesSafely() throws Exception {

        BloomFilter bloomFilter = BloomFilter.createOptimal(2000, 0.01);

        int threads = 8;
        int itemsPerThread = 200;

        ExecutorService executor =
                Executors.newFixedThreadPool(threads);

        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int t = 0; t < threads; t++) {

                final int threadId = t;

                futures.add(executor.submit(() -> {
                    startLatch.await();

                    for (int i = 0; i < itemsPerThread; i++) {

                        String txId = "CONC-" + threadId + "-" + i;

                        bloomFilter.add(txId);

                        assertTrue(bloomFilter.mightContain(txId));
                    }

                    return null;
                }));
            }

            startLatch.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }

            for (int t = 0; t < threads; t++) {
                for (int i = 0; i < itemsPerThread; i++) {

                    assertTrue(
                            bloomFilter.mightContain(
                                    "CONC-" + t + "-" + i
                            )
                    );
                }
            }

        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }
}
