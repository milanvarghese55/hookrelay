package com.hookrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "hookrelay")
public record HookRelayProperties(
        Worker worker,
        Lease lease,
        Backoff backoff,
        Circuit circuit,
        SecretRotation secretRotation,
        Signature signature,
        Demo demo,
        Http http
) {
    public HookRelayProperties {
        if (worker == null) {
            worker = new Worker(true, 8, 10, 200);
        }
        if (lease == null) {
            lease = new Lease(30_000, 2_000);
        }
        if (backoff == null) {
            backoff = new Backoff(1_000, 300_000);
        }
        if (circuit == null) {
            circuit = new Circuit(5, 30_000, 1_000);
        }
        if (secretRotation == null) {
            secretRotation = new SecretRotation(86_400_000);
        }
        if (signature == null) {
            signature = new Signature(300);
        }
        if (demo == null) {
            demo = new Demo(true);
        }
        if (http == null) {
            http = new Http(2_000);
        }
    }

    public record Worker(boolean enabled, int poolSize, int batchSize, long pollIntervalMs) {
        public Worker {
            if (poolSize <= 0) poolSize = 8;
            if (batchSize <= 0) batchSize = 10;
            if (pollIntervalMs <= 0) pollIntervalMs = 200;
        }
    }

    public record Lease(long durationMs, long reaperIntervalMs) {
        public Lease {
            if (durationMs <= 0) durationMs = 30_000;
            if (reaperIntervalMs <= 0) reaperIntervalMs = 2_000;
        }
    }

    public record Backoff(long baseMs, long capMs) {
        public Backoff {
            if (baseMs <= 0) baseMs = 1_000;
            if (capMs <= 0) capMs = 300_000;
        }
    }

    public record Circuit(int failureThreshold, long cooldownMs, long tickIntervalMs) {
        public Circuit {
            if (failureThreshold <= 0) failureThreshold = 5;
            if (cooldownMs <= 0) cooldownMs = 30_000;
            if (tickIntervalMs <= 0) tickIntervalMs = 1_000;
        }
    }

    public record SecretRotation(long gracePeriodMs) {
        public SecretRotation {
            if (gracePeriodMs <= 0) gracePeriodMs = 86_400_000;
        }
    }

    public record Signature(long toleranceSeconds) {
        public Signature {
            if (toleranceSeconds <= 0) toleranceSeconds = 300;
        }
    }

    public record Demo(boolean enabled) {}

    public record Http(long connectTimeoutMs) {
        public Http {
            if (connectTimeoutMs <= 0) connectTimeoutMs = 2_000;
        }
    }
}
