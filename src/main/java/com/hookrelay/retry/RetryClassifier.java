package com.hookrelay.retry;

public final class RetryClassifier {

    private RetryClassifier() {}

    public static boolean isSuccess(Integer status) {
        return status != null && status >= 200 && status < 300;
    }

    public static boolean isRetryableStatus(Integer status) {
        if (status == null) {
            return true;
        }
        if (status == 408 || status == 429) {
            return true;
        }
        return status >= 500;
    }

    public static boolean isTerminalClientError(Integer status) {
        return status != null && status >= 400 && status < 500 && status != 408 && status != 429;
    }

    public static boolean countsTowardCircuit(Integer status, boolean transportError) {
        if (transportError) {
            return true;
        }
        if (status == null) {
            return true;
        }
        return status == 429 || status >= 500;
    }
}
