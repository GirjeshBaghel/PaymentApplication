package com.example.payment.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record PaymentResponse(
        String transactionId,
        BigDecimal amount,
        String currency,
        Instant processedAt,
        String status
) {
}
