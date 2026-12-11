package com.example.payment.config;

import com.example.payment.bloomfilter.BloomFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures the application's {@link BloomFilter} bean.
 *
 * <p>Defaults are sized for 1,000,000 expected transactions at a 1% false-positive rate:
 * {@code m = 9,585,059} bits and {@code k = 7} hash functions.
 */
@Configuration
public class BloomFilterConfig {

    @Bean
    public BloomFilter bloomFilter(
            @Value("${bloom.filter.bit-array-size:9585059}") int bitArraySize,
            @Value("${bloom.filter.hash-functions:7}") int hashFunctionCount) {
        return new BloomFilter(bitArraySize, hashFunctionCount);
    }
}
