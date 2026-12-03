package ao.confirma.apiv1;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lado do banco (ex.: backend do Kianda Bank, fictício): valida um webhook do Confirma antes de o processar.
 * 1) assinatura HMAC-SHA256 sobre "timestamp.corpo"; 2) timestamp dentro da tolerância (contra repetição);
 * 3) event_id ainda não processado (idempotência).
 */
public final class WebhookVerifier {

    public enum Result { ACCEPTED, DUPLICATE, INVALID_SIGNATURE, STALE_TIMESTAMP, MISSING_HEADERS }

    private final byte[] secret;
    private final long toleranceSeconds;
    private final Set<String> processed = ConcurrentHashMap.newKeySet();

    public WebhookVerifier(String secret, long toleranceSeconds) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.toleranceSeconds = toleranceSeconds;
    }

    public Result verify(String eventId, String timestamp, String signature, String body) {
        if (eventId == null || timestamp == null || signature == null) return Result.MISSING_HEADERS;
        String expected = "sha256=" + Outbox.sign(secret, timestamp + "." + body);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8)))
            return Result.INVALID_SIGNATURE;   // comparação em tempo constante
        long ts;
        try { ts = Long.parseLong(timestamp); } catch (NumberFormatException e) { return Result.STALE_TIMESTAMP; }
        if (Math.abs(Instant.now().getEpochSecond() - ts) > toleranceSeconds) return Result.STALE_TIMESTAMP;
        return processed.add(eventId) ? Result.ACCEPTED : Result.DUPLICATE;
    }
}
