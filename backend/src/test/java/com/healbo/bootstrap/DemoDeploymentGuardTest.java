package com.healbo.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DemoDeploymentGuardTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(DemoDeploymentGuard.class);

    @Test
    void loopbackDefaultsRemainAvailableForLocalDemo() {
        context.run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void nonLoopbackDefaultsFailClosed() {
        context.withPropertyValues("healbo.deployment.api-bind-address=0.0.0.0")
            .run(ctx -> {
                assertThat(ctx).hasFailed();
                assertThat(ctx.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("explicit secret overrides");
            });
    }

    @Test
    void nonLoopbackExplicitSecretsWithoutSeedAccountsAreAccepted() {
        context.withPropertyValues(
                "healbo.deployment.api-bind-address=0.0.0.0",
                "healbo.demo.seed-accounts=false",
                "spring.datasource.password=explicit-database-secret",
                "healbo.ai.api-key=explicit-model-secret",
                "healbo.booking.preview-secret=explicit-preview-secret")
            .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void nonLoopbackSeedAccountsRequireExplicitPasswords() {
        context.withPropertyValues(
                "healbo.deployment.web-bind-address=0.0.0.0",
                "healbo.demo.seed-accounts=true",
                "spring.datasource.password=explicit-database-secret",
                "healbo.ai.api-key=explicit-model-secret",
                "healbo.booking.preview-secret=explicit-preview-secret")
            .run(ctx -> {
                assertThat(ctx).hasFailed();
                assertThat(ctx.getStartupFailure()).hasStackTraceContaining("HEALBO_DEMO_PATIENT_PASSWORD");
            });
    }
}
