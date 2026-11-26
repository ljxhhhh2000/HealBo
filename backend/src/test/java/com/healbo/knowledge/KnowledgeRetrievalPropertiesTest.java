package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KnowledgeRetrievalPropertiesTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void usesConservativeDefaultSimilarityThreshold() {
        contextRunner.run(context -> assertThat(context.getBean(KnowledgeRetrievalProperties.class)
            .minimumSimilarity()).isEqualTo(0.65));
    }

    @Test
    void allowsExplicitThresholdOverride() {
        contextRunner.withPropertyValues("healbo.knowledge.minimum-similarity=0.8")
            .run(context -> assertThat(context.getBean(KnowledgeRetrievalProperties.class)
                .minimumSimilarity()).isEqualTo(0.8));
    }

    @Test
    void rejectsNonFiniteOrOutOfRangeThreshold() {
        assertThatThrownBy(() -> new KnowledgeRetrievalProperties(Double.NaN))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KnowledgeRetrievalProperties(-0.01))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KnowledgeRetrievalProperties(1.01))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @EnableConfigurationProperties(KnowledgeRetrievalProperties.class)
    static class PropertiesConfiguration {}
}
