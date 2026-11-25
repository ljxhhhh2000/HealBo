package com.healbo.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "healbo.ai")
public record AiProperties(
    String baseUrl,
    String apiKey,
    String chatModel,
    String embeddingModel,
    int embeddingDimension,
    String milvusHost,
    int milvusPort
) {}
