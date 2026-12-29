package com.flowkoin.web;

import io.swagger.v3.core.converter.ModelConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Adds to the generated document what the signatures of the controllers do not say. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("springdoc.api-docs.enabled")
class OpenApiConfiguration {

    @Bean
    ModelConverter moneySchema() {
        return new MoneySchema();
    }
}
