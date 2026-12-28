package com.flowkoin.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SecurityProperties.class)
    static class Binding {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Binding.class)
            .withPropertyValues(
                    "flowkoin.security.registration-enabled=true",
                    "flowkoin.security.password-strength=12",
                    "flowkoin.security.session-max-lifetime=12h",
                    "flowkoin.security.max-request-body=16KB",
                    "flowkoin.security.attempt-cleanup-interval=1h",
                    "flowkoin.security.login.max-per-email-and-ip=5",
                    "flowkoin.security.login.max-per-ip=50",
                    "flowkoin.security.login.window=15m",
                    "flowkoin.security.registration.max-per-ip=5",
                    "flowkoin.security.registration.window=1h",
                    "flowkoin.security.hashing.max-concurrent=4",
                    "flowkoin.security.hashing.max-wait=2s");

    @Test
    void shouldAcceptTheShippedValues() {
        runner.run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "password-strength=3",
            "session-max-lifetime=0s",
            "max-request-body=2MB",
            "attempt-cleanup-interval=0s",
            "login.max-per-email-and-ip=0",
            "login.max-per-email-and-ip=51",
            "login.window=0s",
            "registration.max-per-ip=0",
            "registration.window=-1h",
            "hashing.max-concurrent=0",
            "hashing.max-wait=-1s"
    })
    void shouldRefuseToStartWithUnsafeValue(String property) {
        runner.withPropertyValues("flowkoin.security." + property)
                .run(context -> assertThat(context).hasFailed());
    }
}
