package com.hookrelay.delivery;

public record DeliveryResult(
        Integer httpStatus,
        int latencyMs,
        String responseExcerpt,
        String errorExcerpt,
        Long retryAfterMs,
        boolean transportError
) {
    public boolean success() {
        return httpStatus != null && httpStatus >= 200 && httpStatus < 300;
    }
}
