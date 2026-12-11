package com.example.payment.service;

public class DuplicatePaymentException extends RuntimeException {
    public DuplicatePaymentException(String transactionId) {
        super("Duplicate transaction: " + transactionId);
    }
}
