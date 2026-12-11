package com.example.payment.controller;

import com.example.payment.bloomfilter.BloomFilter;
import com.example.payment.dto.PaymentRequest;
import com.example.payment.dto.PaymentResponse;
import com.example.payment.service.PaymentService;
import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class PaymentController {

    private final PaymentService paymentService;
    private final BloomFilter bloomFilter;

    public PaymentController(PaymentService paymentService, BloomFilter bloomFilter) {
        this.paymentService = paymentService;
        this.bloomFilter = bloomFilter;
    }

    @PostMapping("/payments")
    public ResponseEntity<PaymentResponse> processPayment(
            @Valid @RequestBody PaymentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(paymentService.processPayment(request));
    }

    @GetMapping("/payments/{transactionId}")
    public PaymentResponse getPayment(@PathVariable String transactionId) {
        return paymentService.getPayment(transactionId);
    }

    @GetMapping("/bloom-filter/check/{transactionId}")
    public Map<String, Object> checkBloomFilter(@PathVariable String transactionId) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("transactionId", transactionId);
        response.put("mightContain", bloomFilter.mightContain(transactionId));
        return response;
    }
}
