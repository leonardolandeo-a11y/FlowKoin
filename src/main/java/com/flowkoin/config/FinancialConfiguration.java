package com.flowkoin.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;

import java.time.Clock;
import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
@EnableResilientMethods
public class FinancialConfiguration {

    // The zone decides which calendar day is "today". Instants do not depend on it.
    @Bean
    Clock clock(@Value("${flowkoin.time-zone}") ZoneId zone) {
        return Clock.system(zone);
    }
}
