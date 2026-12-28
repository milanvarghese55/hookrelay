package com.hookrelay.crypto;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Stripe-style HMAC-SHA256 webhook signatures.
 * Signed payload is {@code timestamp + "." + rawBody}.
 */
public final class HmacSigner {

    private HmacSigner() {}

    public static String hmacSha256Hex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Unable to compute HMAC-SHA256", e);
        }
    }

    public static String sign(String secret, long timestampSeconds, String body) {
        return hmacSha256Hex(secret, timestampSeconds + "." + body);
    }

    public static String header(long timestampSeconds, String... signatures) {
        StringBuilder sb = new StringBuilder("t=").append(timestampSeconds);
        for (String signature : signatures) {
            if (signature != null && !signature.isBlank()) {
                sb.append(",v1=").append(signature);
            }
        }
        return sb.toString();
    }

    public static boolean verify(String secret, String header, String body, long nowSeconds, long toleranceSeconds) {
        Parsed parsed = parse(header);
        if (parsed == null) {
            return false;
        }
        if (Math.abs(nowSeconds - parsed.timestampSeconds) > toleranceSeconds) {
            return false;
        }
        String expected = sign(secret, parsed.timestampSeconds, body);
        for (String candidate : parsed.signatures) {
            if (constantTimeEquals(expected, candidate)) {
                return true;
            }
        }
        return false;
    }

    public static boolean verifyAny(List<String> secrets, String header, String body, long nowSeconds, long toleranceSeconds) {
        for (String secret : secrets) {
            if (secret != null && verify(secret, header, body, nowSeconds, toleranceSeconds)) {
                return true;
            }
        }
        return false;
    }

    static Parsed parse(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        Long timestamp = null;
        List<String> signatures = new ArrayList<>();
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            String key = kv[0].trim().toLowerCase(Locale.ROOT);
            String value = kv[1].trim();
            if ("t".equals(key)) {
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            } else if ("v1".equals(key)) {
                signatures.add(value);
            }
        }
        if (timestamp == null || signatures.isEmpty()) {
            return null;
        }
        return new Parsed(timestamp, signatures);
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        byte[] left = a.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        byte[] right = b.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(left, right);
    }

    record Parsed(long timestampSeconds, List<String> signatures) {}
}
