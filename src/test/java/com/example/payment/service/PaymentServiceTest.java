
package com.example.payment.service;

import static org.hibernate.validator.internal.util.Contracts.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import com.example.payment.bloomfilter.BloomFilter;
import com.example.payment.dto.PaymentRequest;
import com.example.payment.dto.PaymentResponse;
import com.example.payment.entity.Payment;
import com.example.payment.repository.PaymentRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

@SpringBootTest
class PaymentServiceTest {

    @Autowired
    private PaymentService paymentService;

    @SpyBean
    private PaymentRepository repository;

    @Autowired
    private BloomFilter bloomFilter;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        bloomFilter.clear();
        reset(repository);
    }

    @Test
    void processesNewPaymentAndSkipsInitialDatabaseLookup() {

        PaymentRequest request = new PaymentRequest(
                "TXN-NEW-1001",
                new BigDecimal("1500.00"),
                "INR"
        );

        PaymentResponse response =
                paymentService.processPayment(request);

        assertEquals("TXN-NEW-1001", response.transactionId());
        assertEquals(
                "Payment processed successfully",
                response.status()
        );

        assertTrue(bloomFilter.mightContain("TXN-NEW-1001"));

        verify(repository, never())
                .existsByTransactionId(anyString());

        verify(repository, never())
                .findByTransactionId(anyString());
    }

    @Test
    void rejectsDuplicatePaymentAfterVerifyingInDatabase() {

        PaymentRequest request = new PaymentRequest(
                "TXN-DUP-1002",
                new BigDecimal("1500.00"),
                "INR"
        );

        paymentService.processPayment(request);

        assertThrows(
                DuplicatePaymentException.class,
                () -> paymentService.processPayment(request)
        );

        verify(repository)
                .existsByTransactionId("TXN-DUP-1002");

        assertEquals(1L, repository.count());
    }

    @Test
    void processesPaymentNormallyWhenBloomFilterProducesFalsePositive() {

        String txId = "TXN-FP-1003";

        // Add ID to Bloom Filter without inserting into database.
        bloomFilter.add(txId);

        PaymentResponse response =
                paymentService.processPayment(
                        new PaymentRequest(
                                txId,
                                new BigDecimal("250.00"),
                                "INR"
                        )
                );

        assertEquals(txId, response.transactionId());

        assertEquals(
                "Payment processed successfully",
                response.status()
        );

        verify(repository).existsByTransactionId(txId);

        assertEquals(1L, repository.count());
    }

    @Test
    void rejectsNullPaymentRequest() {

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.processPayment(null)
        );

        assertEquals(0L, repository.count());
    }

    @Test
    void rejectsNullTransactionId() {

        PaymentRequest request = new PaymentRequest(
                null,
                new BigDecimal("100.00"),
                "INR"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.processPayment(request)
        );

        assertEquals(0L, repository.count());

        verify(repository, never())
                .existsByTransactionId(anyString());
    }

    @Test
    void rejectsEmptyTransactionId() {

        PaymentRequest request = new PaymentRequest(
                "",
                new BigDecimal("100.00"),
                "INR"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.processPayment(request)
        );

        assertEquals(0L, repository.count());
    }

    @Test
    void rejectsBlankTransactionId() {

        PaymentRequest request = new PaymentRequest(
                "   ",
                new BigDecimal("100.00"),
                "INR"
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.processPayment(request)
        );

        assertEquals(0L, repository.count());
    }

    @Test
    void preservesTransactionUniquenessUnderConcurrentDuplicateRequests()
            throws Exception {

        int concurrentRequests = 16;

        String txId = "TXN-CONC-1004";

        ExecutorService executor =
                Executors.newFixedThreadPool(concurrentRequests);

        CountDownLatch readyLatch =
                new CountDownLatch(concurrentRequests);

        CountDownLatch startLatch =
                new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger duplicateCount = new AtomicInteger();

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < concurrentRequests; i++) {

                futures.add(executor.submit(() -> {

                    readyLatch.countDown();

                    startLatch.await();

                    try {
                        paymentService.processPayment(
                                new PaymentRequest(
                                        txId,
                                        new BigDecimal("500.00"),
                                        "INR"
                                )
                        );

                        successCount.incrementAndGet();

                    } catch (DuplicatePaymentException expected) {
                        duplicateCount.incrementAndGet();
                    }

                    return null;
                }));
            }

            assertTrue(
                    readyLatch.await(5, TimeUnit.SECONDS)
            );

            startLatch.countDown();

            for (Future<?> future : futures) {
                future.get(15, TimeUnit.SECONDS);
            }

            assertEquals(1, successCount.get());

            assertEquals(
                    concurrentRequests - 1,
                    duplicateCount.get()
            );

            assertEquals(1L, repository.count());

        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }


    @Test
    void processesConcurrentDistinctTransactionsSafely() throws Exception {

        int concurrentRequests = 20;

        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);

        CountDownLatch readyLatch = new CountDownLatch(concurrentRequests);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Future<PaymentResponse>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < concurrentRequests; i++) {

                final String txId = "TXN-DISTINCT-" + i;

                futures.add(executor.submit(() -> {

                    readyLatch.countDown();

                    if (!startLatch.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Start signal timed out");
                    }

                    return paymentService.processPayment(
                            new PaymentRequest(
                                    txId,
                                    new BigDecimal("100.00"),
                                    "INR"
                            )
                    );
                }));
            }

            assertTrue(readyLatch.await(10, TimeUnit.SECONDS));

            startLatch.countDown();

            // Verify every payment response
            for (Future<PaymentResponse> future : futures) {
                PaymentResponse response = future.get(30, TimeUnit.SECONDS);

                assertNotNull(response);
                assertEquals("Payment processed successfully", response.status());
            }

            // Verify all payments are stored in database
            assertEquals(concurrentRequests, repository.count());

            // Verify all IDs are present in Bloom Filter
            for (int i = 0; i < concurrentRequests; i++) {

                String txId = "TXN-DISTINCT-" + i;

                assertTrue(
                        bloomFilter.mightContain(txId),
                        "Bloom Filter should contain: " + txId
                );
            }

        } finally {
            startLatch.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(10, TimeUnit.SECONDS),
                    "Executor did not terminate"
            );
        }
    }

    @Test
    void retrievesPersistedPaymentAndThrowsWhenMissing() {

        paymentService.processPayment(
                new PaymentRequest(
                        "TXN-GET-1005",
                        new BigDecimal("99.50"),
                        "USD"
                )
        );

        PaymentResponse found =
                paymentService.getPayment("TXN-GET-1005");

        assertEquals("TXN-GET-1005", found.transactionId());
        assertEquals("Payment found", found.status());

        assertThrows(
                PaymentNotFoundException.class,
                () -> paymentService.getPayment("TXN-MISSING")
        );
    }

    @Test
    void rejectsNullAndBlankTransactionIdWhenRetrievingPayment() {

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.getPayment(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.getPayment("")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> paymentService.getPayment("   ")
        );
    }

    @Test
    void warmsUpBloomFilterFromPersistedTransactions() {

        repository.saveAndFlush(
                new Payment(
                        "TXN-WARM-1006",
                        new BigDecimal("750.00"),
                        "INR"
                )
        );

        bloomFilter.clear();

        paymentService.warmUpBloomFilter();

        assertTrue(
                bloomFilter.mightContain("TXN-WARM-1006")
        );
    }
}
