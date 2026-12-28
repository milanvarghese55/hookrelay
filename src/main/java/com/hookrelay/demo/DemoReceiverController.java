package com.hookrelay.demo;

import com.hookrelay.config.HookRelayProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@RestController
@RequestMapping("/demo/receiver")
@ConditionalOnProperty(prefix = "hookrelay.demo", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DemoReceiverController {

    public enum Mode { SUCCESS, FAIL, RATE_LIMIT, SLOW }

    public record ReceivedDelivery(
            Instant receivedAt,
            String deliveryId,
            String signature,
            String body,
            Mode mode,
            int status
    ) {}

    public record ModeRequest(Mode mode, Integer slowMs) {}

    private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.SUCCESS);
    private volatile int slowMs = 2500;
    private final Deque<ReceivedDelivery> recent = new ArrayDeque<>();
    private final HookRelayProperties properties;

    public DemoReceiverController(HookRelayProperties properties) {
        this.properties = properties;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> receive(
            @RequestBody(required = false) String body,
            @RequestHeader(value = "X-HookRelay-Id", required = false) String deliveryId,
            @RequestHeader(value = "X-HookRelay-Signature", required = false) String signature
    ) throws InterruptedException {
        Mode current = mode.get();
        int status;
        HttpHeaders headers = new HttpHeaders();
        switch (current) {
            case FAIL -> status = 500;
            case RATE_LIMIT -> {
                status = 429;
                headers.add("Retry-After", "1");
            }
            case SLOW -> {
                Thread.sleep(Math.max(0, slowMs));
                status = 200;
            }
            default -> status = 200;
        }
        remember(new ReceivedDelivery(Instant.now(), deliveryId, signature, body == null ? "" : body, current, status));
        return ResponseEntity.status(status).headers(headers).body(Map.of(
                "ok", status < 300,
                "mode", current.name(),
                "deliveryId", deliveryId == null ? "" : deliveryId
        ));
    }

    @GetMapping
    public Map<String, Object> status() {
        synchronized (recent) {
            return Map.of(
                    "enabled", properties.demo().enabled(),
                    "mode", mode.get().name(),
                    "slowMs", slowMs,
                    "received", new ArrayList<>(recent)
            );
        }
    }

    @PutMapping("/mode")
    public Map<String, Object> setMode(@RequestBody ModeRequest request) {
        if (request.mode() != null) {
            mode.set(request.mode());
        }
        if (request.slowMs() != null && request.slowMs() >= 0) {
            slowMs = request.slowMs();
        }
        return status();
    }

    public void reset() {
        mode.set(Mode.SUCCESS);
        synchronized (recent) {
            recent.clear();
        }
    }

    public Mode currentMode() {
        return mode.get();
    }

    public int receivedCount() {
        synchronized (recent) {
            return recent.size();
        }
    }

    private void remember(ReceivedDelivery delivery) {
        synchronized (recent) {
            recent.addFirst(delivery);
            while (recent.size() > 50) {
                recent.removeLast();
            }
        }
    }

    private static String excerpt(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 400 ? body : body.substring(0, 400);
    }
}
