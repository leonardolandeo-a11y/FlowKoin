package com.flowkoin.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableResilientMethods
public class FinancialConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
