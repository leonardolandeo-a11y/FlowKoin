package com.flowkoin.config;

import com.flowkoin.service.AuthenticationService;
import com.flowkoin.service.SecurityProperties;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.session.jdbc.PostgreSqlJdbcIndexedSessionRepositoryCustomizer;

import java.time.Clock;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SecurityProperties.class)
@EnableScheduling
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            CookieCsrfTokenRepository csrfTokenRepository,
            SecurityContextRepository securityContextRepository,
            AuthenticationService authenticationService,
            Clock clock,
            SecurityProperties properties
    ) throws Exception {

        return http
                .authorizeHttpRequests(requests -> requests
                        // Lets an error page report the original status.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/auth/register", "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        // Closed by default: a new endpoint needs a login
                        // unless it is listed above.
                        .anyRequest().authenticated())
                .csrf(csrf -> {
                    csrf.spa();
                    csrf.csrfTokenRepository(csrfTokenRepository);
                })
                .securityContext(context -> context
                        .securityContextRepository(securityContextRepository))
                .addFilterAfter(
                        new SessionValidationFilter(
                                authenticationService, clock, properties.sessionMaxLifetime()),
                        SecurityContextHolderFilter.class)
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(
                                HttpStatus.NO_CONTENT)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                ProblemResponses.write(response, HttpStatus.UNAUTHORIZED,
                                        "Authentication is required"))
                        // Also answers a missing or wrong CSRF token.
                        .accessDeniedHandler((request, response, exception) ->
                                ProblemResponses.write(response, HttpStatus.FORBIDDEN,
                                        "Access is denied")))
                // Would create a session for every anonymous request.
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    // JavaScript must read this cookie to copy it into the X-XSRF-TOKEN header.
    @Bean
    CookieCsrfTokenRepository csrfTokenRepository(
            @Value("${server.servlet.session.cookie.secure}") boolean secure
    ) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie.secure(secure).sameSite("Strict"));
        return repository;
    }

    @Bean
    PasswordEncoder passwordEncoder(SecurityProperties properties) {
        PasswordEncoder bcrypt = new BCryptPasswordEncoder(properties.passwordStrength());
        DelegatingPasswordEncoder encoder =
                new DelegatingPasswordEncoder("bcrypt", Map.of("bcrypt", bcrypt));

        // A stored value without a prefix is a failed login, not a server error.
        encoder.setDefaultPasswordEncoderForMatches(bcrypt);
        return new BoundedPasswordEncoder(
                encoder,
                properties.hashing().maxConcurrent(),
                properties.hashing().maxWait());
    }

    // Concurrent requests of one session may write the same attribute.
    @Bean
    PostgreSqlJdbcIndexedSessionRepositoryCustomizer sessionRepositoryCustomizer() {
        return new PostgreSqlJdbcIndexedSessionRepositoryCustomizer();
    }
}
