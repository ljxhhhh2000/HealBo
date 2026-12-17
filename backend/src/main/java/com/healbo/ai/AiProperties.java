package com.healbo.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.util.StringUtils;

@ConfigurationProperties(prefix = "healbo.ai")
public record AiProperties(
    String baseUrl,
    String apiKey,
    String chatModel,
    String embeddingModel,
    int embeddingDimension,
    String milvusHost,
    int milvusPort,
    String embeddingBaseUrl,
    String embeddingApiKey,
    String embeddingQueryInstruction,
    String milvusCollection
) {
    @ConstructorBinding
    public AiProperties {
        if (!StringUtils.hasText(embeddingBaseUrl)) {
            if (StringUtils.hasText(embeddingApiKey)) {
                throw new IllegalArgumentException("AI_EMBEDDING_API_KEY requires AI_EMBEDDING_BASE_URL");
            }
            embeddingBaseUrl = baseUrl;
            embeddingApiKey = apiKey;
        } else if (!StringUtils.hasText(embeddingApiKey)) {
            embeddingApiKey = null;
        }
        if (!StringUtils.hasText(milvusCollection)) {
            milvusCollection = "healbo_knowledge";
        }
    }

    public AiProperties(String baseUrl, String apiKey, String chatModel, String embeddingModel,
                        int embeddingDimension, String milvusHost, int milvusPort) {
        this(baseUrl, apiKey, chatModel, embeddingModel, embeddingDimension, milvusHost, milvusPort,
            null, null, null, null);
    }
}
