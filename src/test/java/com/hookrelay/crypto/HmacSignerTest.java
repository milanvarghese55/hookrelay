package com.hookrelay.crypto;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HmacSignerTest {

    @Test
    void signsAndVerifiesPayload() {
        String secret = "whsec_test_secret";
        String body = "{\"id\":\"evt_1\"}";
        long ts = Instant.now().getEpochSecond();
        String header = HmacSigner.header(ts, HmacSigner.sign(secret, ts, body));

        assertTrue(HmacSigner.verify(secret, header, body, ts, 300));
        assertFalse(HmacSigner.verify(secret, header, body + "x", ts, 300));
        assertFalse(HmacSigner.verify("other", header, body, ts, 300));
    }

    @Test
    void rejectsExpiredTimestamps() {
        String secret = "whsec_test_secret";
        String body = "{}";
        long ts = 1_700_000_000L;
        String header = HmacSigner.header(ts, HmacSigner.sign(secret, ts, body));
        assertFalse(HmacSigner.verify(secret, header, body, ts + 301, 300));
        assertTrue(HmacSigner.verify(secret, header, body, ts + 10, 300));
    }

    @Test
    void acceptsEitherSignatureDuringRotation() {
        String current = "whsec_current";
        String previous = "whsec_previous";
        String body = "{\"ok\":true}";
        long ts = Instant.now().getEpochSecond();
        String header = HmacSigner.header(
                ts,
                HmacSigner.sign(current, ts, body),
                HmacSigner.sign(previous, ts, body)
        );
        assertTrue(HmacSigner.verifyAny(List.of(current, previous), header, body, ts, 300));
        assertTrue(HmacSigner.verify(previous, header, body, ts, 300));
    }
}
