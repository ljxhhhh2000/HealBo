package com.healbo.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class ModelCallLogger {
    private static final Logger logger = LoggerFactory.getLogger(ModelCallLogger.class);

    public void log(
            String userId,
            String traceId,
            String operation,
            long latencyMs,
            boolean success,
            int sourceCount
    ) {
        // Deliberately omit user ID, prompts, responses, and credentials. Task 7 can
        // add a keyed user hash and model/token metadata without changing callers.
        logger.info("model_call traceId={} operation={} latencyMs={} sourceCount={} outcome={}",
            traceId, operation, latencyMs, sourceCount, success ? "SUCCESS" : "FAILURE");
    }
}
