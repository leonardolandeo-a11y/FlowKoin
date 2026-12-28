package com.flowkoin.config;

import com.flowkoin.service.SecurityProperties;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

final class SecurityPropertiesFixture {

    static SecurityProperties withMaxBody(DataSize maxBody) {
        return new SecurityProperties(true, 4, Duration.ofHours(12), maxBody, Duration.ofHours(1),
                new SecurityProperties.Login(5, 50, Duration.ofMinutes(15)),
                new SecurityProperties.Registration(5, Duration.ofHours(1)),
                new SecurityProperties.Hashing(4, Duration.ofSeconds(2)));
    }
}
