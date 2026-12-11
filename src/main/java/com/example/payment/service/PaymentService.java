package com.example.payment.service;

import com.example.payment.bloomfilter.BloomFilter;
import com.example.payment.dto.PaymentRequest;
import com.example.payment.dto.PaymentResponse;
import com.example.payment.entity.Payment;
import com.example.payment.repository.PaymentRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;


@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository repository;
    private final BloomFilter bloomFilter;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public PaymentService(
            PaymentRepository repository,
            BloomFilter bloomFilter,
            TransactionTemplate transactionTemplate) {
        this.repository = repository;
        this.bloomFilter = bloomFilter;
        this.transactionTemplate = transactionTemplate;
    }

    public PaymentService(PaymentRepository repository, BloomFilter bloomFilter) {
        this(repository, bloomFilter, null);
    }


    @EventListener(ApplicationReadyEvent.class)
    public void warmUpBloomFilter() {
        List<String> existingIds = repository.findAllTransactionIds();
        for (String transactionId : existingIds) {
            if (transactionId != null && !transactionId.isEmpty()) {
                bloomFilter.add(transactionId);
            }
        }
        if (!existingIds.isEmpty()) {
            log.info("Warmed up Bloom Filter with {} persisted transaction IDs", existingIds.size());
        }
    }


    public PaymentResponse processPayment(PaymentRequest request) {
        if (request == null || request.transactionId() == null || request.transactionId().isBlank()) {
            throw new IllegalArgumentException("transactionId must not be null or blank");
        }
        String transactionId = request.transactionId();

        // Step 1 & 2: Check Bloom Filter; only hit DB for existence check when filter returns true.
        if (bloomFilter.mightContain(transactionId)) {
            if (repository.existsByTransactionId(transactionId)) {
                log.debug("Bloom Filter hit confirmed as duplicate in database for {}", transactionId);
                throw new DuplicatePaymentException(transactionId);
            }
            log.debug("Bloom Filter false positive for {}; proceeding after DB verification", transactionId);
        } else {
            log.debug("Bloom Filter negative for {}; skipping initial DB existence check", transactionId);
        }

        // Step 3 & 4: Persist inside transaction with DB unique constraint enforcement.
        Payment persisted = persistPayment(request);

        // Step 5: Update Bloom Filter only after transaction commit succeeds.
        bloomFilter.add(transactionId);

        return toResponse(persisted, "Payment processed successfully");
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPayment(String transactionId) {
        if (transactionId == null || transactionId.isBlank()) {
            throw new IllegalArgumentException("transactionId must not be null or blank");
        }
        Payment payment = repository.findByTransactionId(transactionId)
                .orElseThrow(() -> new PaymentNotFoundException(transactionId));
        return toResponse(payment, "Payment found");
    }

    private Payment persistPayment(PaymentRequest request) {
        try {
            if (transactionTemplate != null) {
                return transactionTemplate.execute(status -> repository.saveAndFlush(
                        new Payment(request.transactionId(), request.amount(), request.currency())));
            }
            return repository.saveAndFlush(
                    new Payment(request.transactionId(), request.amount(), request.currency()));
        }catch (DataIntegrityViolationException exception) {

            if (repository.existsByTransactionId(request.transactionId())) {
                throw new DuplicatePaymentException(request.transactionId());
            }

            throw exception;
        }
    }

    private PaymentResponse toResponse(Payment payment, String status) {
        return new PaymentResponse(
                payment.getTransactionId(),
                payment.getAmount(),
                payment.getCurrency(),
                payment.getProcessedAt(),
                status);
    }
}
