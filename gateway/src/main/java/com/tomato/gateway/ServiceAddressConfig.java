package com.tomato.gateway;

import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Docker gives a service a new address when its container is recreated, and lets clients remember the old one
 * for 10 minutes. The old address can by then belong to another service, so the gateway asks again after 5 seconds.
 */
@Configuration
class ServiceAddressConfig {

    @Bean
    HttpClientCustomizer shortLivedAddresses() {
        return client -> client.resolver(dns -> dns
                .cacheMaxTimeToLive(Duration.ofSeconds(5))
                .cacheNegativeTimeToLive(Duration.ofSeconds(1)));
    }
}
