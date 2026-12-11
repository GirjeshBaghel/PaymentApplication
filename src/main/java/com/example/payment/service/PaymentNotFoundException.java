package com.example.payment.service;

public class PaymentNotFoundException extends RuntimeException {
    public PaymentNotFoundException(String transactionId) {
        super("Payment not found: " + transactionId);
    }
}
