package com.github.yildizmy.degradation;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RetryableErrorResponse(
        int status,
        String errorCode,
        String message,
        int retryAfterSeconds,
        String compensationId,
        String degradationLevel
) {}
