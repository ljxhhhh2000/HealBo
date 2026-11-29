package com.healbo.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class TimeConfig {
    @Bean
    Clock clinicClock(
            @Value("${healbo.booking.clinic-timezone:Asia/Shanghai}") String clinicTimezone
    ) {
        return Clock.system(ZoneId.of(clinicTimezone));
    }
}
