package com.github.yildizmy.degradation;

public class ServiceDegradedException extends RuntimeException {

    private final String errorCode;
    private final int retryAfterSeconds;
    private final String compensationId;

    public ServiceDegradedException(String message, String errorCode, int retryAfterSeconds, String compensationId) {
        super(message);
        this.errorCode = errorCode;
        this.retryAfterSeconds = retryAfterSeconds;
        this.compensationId = compensationId;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public String getCompensationId() {
        return compensationId;
    }
}
