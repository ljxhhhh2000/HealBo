package com.healbo.config;

import com.healbo.common.ApiErrorWriter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {
    private final ApiErrorWriter errorWriter;

    public SecurityConfig(ApiErrorWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers("/actuator/health").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(errorWriter)
                .accessDeniedHandler(errorWriter))
            .formLogin(form -> form
                .failureHandler((request, response, exception) ->
                    errorWriter.commence(request, response, exception)))
            .httpBasic(basic -> basic.authenticationEntryPoint(errorWriter))
            .logout(Customizer.withDefaults());
        return http.build();
    }
}
