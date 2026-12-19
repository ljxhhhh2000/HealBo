package com.healbo.identity;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class LoginTestConfiguration {
    @Bean
    LoginFailureRepository loginFailures() {
        return org.mockito.Mockito.mock(LoginFailureRepository.class);
    }
}
