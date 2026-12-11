
package com.example.payment.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.payment.bloomfilter.BloomFilter;
import com.example.payment.repository.PaymentRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PaymentRepository repository;

    @Autowired
    private BloomFilter bloomFilter;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        bloomFilter.clear();
    }

    @Test
    void processesRetrievesAndChecksPaymentLifecycle() throws Exception {

        String payload = """
                {
                  "transactionId": "TXN10001",
                  "amount": 1500.00,
                  "currency": "INR"
                }
                """;

        mockMvc.perform(get("/api/bloom-filter/check/TXN10001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value("TXN10001"))
                .andExpect(jsonPath("$.mightContain").value(false));

        mockMvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transactionId").value("TXN10001"))
                .andExpect(jsonPath("$.amount").value(1500.00))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.status")
                        .value("Payment processed successfully"));

        mockMvc.perform(get("/api/bloom-filter/check/TXN10001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mightContain").value(true));

        mockMvc.perform(get("/api/payments/TXN10001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value("TXN10001"))
                .andExpect(jsonPath("$.status").value("Payment found"));

        mockMvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error")
                        .value("Duplicate transaction: TXN10001"));
    }

    @Test
    void returnsNotFoundForMissingPayment() throws Exception {

        mockMvc.perform(get("/api/payments/TXN-UNKNOWN"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error")
                        .value("Payment not found: TXN-UNKNOWN"));
    }

    @Test
    void returnsBadRequestForInvalidPaymentPayload() throws Exception {

        String invalidPayload = """
                {
                  "transactionId": "",
                  "amount": -10,
                  "currency": ""
                }
                """;

        mockMvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidPayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error")
                        .value("Validation failed"))
                .andExpect(jsonPath("$.details.transactionId").exists())
                .andExpect(jsonPath("$.details.amount").exists())
                .andExpect(jsonPath("$.details.currency").exists());
    }

    @Test
    void returnsBadRequestForMalformedJsonPayload() throws Exception {

        mockMvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error")
                        .value("Malformed request body"));
    }

    @Test
    void returnsBadRequestForEmptyRequestBody() throws Exception {

        mockMvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnsBadRequestForNullRequestBody() throws Exception {

        mockMvc.perform(post("/api/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest());
    }
}
