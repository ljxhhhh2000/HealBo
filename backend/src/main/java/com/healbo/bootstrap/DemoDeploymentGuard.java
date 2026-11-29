package com.healbo.bootstrap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DemoDeploymentGuard implements InitializingBean {
    private static final Logger logger = LoggerFactory.getLogger(DemoDeploymentGuard.class);
    private static final String DEFAULT_DATABASE_PASSWORD = "healbo_local_only";
    private static final String DEFAULT_MODEL_KEY = "local-test-key";
    private static final String DEFAULT_PREVIEW_SECRET = "local-preview-secret-change-me";
    private static final String DEFAULT_PATIENT_PASSWORD = "Patient@123";
    private static final String DEFAULT_ADMIN_PASSWORD = "Admin@123";

    private final String apiBindAddress;
    private final String webBindAddress;
    private final String databasePassword;
    private final String modelKey;
    private final String previewSecret;
    private final boolean seedAccounts;
    private final String patientPassword;
    private final String adminPassword;

    public DemoDeploymentGuard(
            @Value("${healbo.deployment.api-bind-address:127.0.0.1}") String apiBindAddress,
            @Value("${healbo.deployment.web-bind-address:127.0.0.1}") String webBindAddress,
            @Value("${spring.datasource.password:healbo_local_only}") String databasePassword,
            @Value("${healbo.ai.api-key:local-test-key}") String modelKey,
            @Value("${healbo.booking.preview-secret:local-preview-secret-change-me}") String previewSecret,
            @Value("${healbo.demo.seed-accounts:true}") boolean seedAccounts,
            @Value("${healbo.demo.patient-password:Patient@123}") String patientPassword,
            @Value("${healbo.demo.admin-password:Admin@123}") String adminPassword
    ) {
        this.apiBindAddress = apiBindAddress;
        this.webBindAddress = webBindAddress;
        this.databasePassword = databasePassword;
        this.modelKey = modelKey;
        this.previewSecret = previewSecret;
        this.seedAccounts = seedAccounts;
        this.patientPassword = patientPassword;
        this.adminPassword = adminPassword;
    }

    @Override
    public void afterPropertiesSet() {
        if (isLoopback(apiBindAddress) && isLoopback(webBindAddress)) {
            logger.warn("event=demo_loopback_defaults scope=LOCAL_ONLY seedAccounts={}", seedAccounts);
            return;
        }
        List<String> missing = new ArrayList<>();
        if (isDefault(databasePassword, DEFAULT_DATABASE_PASSWORD)) {
            missing.add("MYSQL_PASSWORD");
        }
        if (isDefault(modelKey, DEFAULT_MODEL_KEY)) {
            missing.add("AI_API_KEY");
        }
        if (isDefault(previewSecret, DEFAULT_PREVIEW_SECRET)) {
            missing.add("BOOKING_PREVIEW_SECRET");
        }
        if (seedAccounts && isDefault(patientPassword, DEFAULT_PATIENT_PASSWORD)) {
            missing.add("HEALBO_DEMO_PATIENT_PASSWORD");
        }
        if (seedAccounts && isDefault(adminPassword, DEFAULT_ADMIN_PASSWORD)) {
            missing.add("HEALBO_DEMO_ADMIN_PASSWORD");
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Non-loopback deployment rejected: explicit secret overrides "
                + "are required for " + String.join(", ", missing)
                + ". Set HEALBO_DEMO_SEED_ACCOUNTS=false to disable seeded demo accounts.");
        }
    }

    private static boolean isLoopback(String address) {
        if (address == null) {
            return false;
        }
        return switch (address.trim().toLowerCase(Locale.ROOT)) {
            case "127.0.0.1", "localhost", "::1" -> true;
            default -> false;
        };
    }

    private static boolean isDefault(String value, String defaultValue) {
        return value == null || value.isBlank() || value.equals(defaultValue);
    }
}
