package com.healbo.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "healbo.knowledge")
public record KnowledgeRetrievalProperties(
    @DefaultValue("0.65") double minimumSimilarity
) {
    public KnowledgeRetrievalProperties {
        if (!Double.isFinite(minimumSimilarity) || minimumSimilarity < 0.0 || minimumSimilarity > 1.0) {
            throw new IllegalArgumentException("minimumSimilarity must be between 0 and 1");
        }
    }
}
