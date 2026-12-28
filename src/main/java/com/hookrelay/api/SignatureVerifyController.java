package com.hookrelay.api;

import com.hookrelay.crypto.HmacSigner;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/signatures")
@Tag(name = "Signatures")
public class SignatureVerifyController {

    public record VerifyRequest(String secret, String header, String body, Long toleranceSeconds) {}

    @PostMapping("/verify")
    @Operation(summary = "Verify a Stripe-style HookRelay signature")
    public Map<String, Object> verify(@RequestBody VerifyRequest request) {
        long tolerance = request.toleranceSeconds() == null ? 300 : request.toleranceSeconds();
        boolean valid = HmacSigner.verify(
                request.secret(),
                request.header(),
                request.body() == null ? "" : request.body(),
                Instant.now().getEpochSecond(),
                tolerance
        );
        return Map.of("valid", valid);
    }
}
