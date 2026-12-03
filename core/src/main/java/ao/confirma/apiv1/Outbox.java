package ao.confirma.apiv1;

import ao.confirma.api.Json;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Transactional Outbox (ADR-012) em memória: o evento é registado no mesmo bloco que a mudança de estado
 * e um worker entrega-o depois, com assinatura HMAC-SHA256, reenvios com espera crescente e estado final.
 * Em produção: tabela outbox no PostgreSQL, na mesma transação da alteração.
 */
public final class Outbox {

    public enum Status { PENDING, DELIVERED, DEAD }

    public static final class Event {
        final String eventId, eventType, institution, body;
        volatile Status status = Status.PENDING;
        volatile int attempts = 0;
        volatile long nextAttemptNanos = 0;
        volatile String lastError;
        Event(String id, String type, String inst, String body) { eventId = id; eventType = type; institution = inst; this.body = body; }
        public String eventId() { return eventId; }
        public String eventType() { return eventType; }
        public Status status() { return status; }
        public int attempts() { return attempts; }
    }

    record Subscription(String url, byte[] secret) { }

    private final List<Event> events = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "confirma-outbox"); t.setDaemon(true); return t; });
    private final AtomicLong seq = new AtomicLong();
    private final long baseBackoffMillis;
    private final int maxAttempts;

    public Outbox(long baseBackoffMillis, int maxAttempts) {
        this.baseBackoffMillis = baseBackoffMillis;
        this.maxAttempts = maxAttempts;
        worker.scheduleWithFixedDelay(this::deliverDue, 50, 50, TimeUnit.MILLISECONDS);
    }

    public void subscribe(String institution, String url, String secret) {
        subscriptions.put(institution, new Subscription(url, secret.getBytes(StandardCharsets.UTF_8)));
    }

    /** Regista o evento. Quem chama fá-lo dentro do mesmo bloco sincronizado da mudança de estado. */
    public String record(String institution, String type, Map<String, Object> data, Instant occurredAt) {
        String id = "EVT-" + String.format("%06d", seq.incrementAndGet());
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("event_id", id);
        e.put("event_type", type);
        e.put("event_version", "1.0");
        e.put("occurred_at", occurredAt.toString());
        e.put("data", data);
        events.add(new Event(id, type, institution, Json.stringify(e)));
        return id;
    }

    public List<Event> events(String institution) {
        synchronized (events) { return events.stream().filter(e -> e.institution.equals(institution)).toList(); }
    }

    public void stop() { worker.shutdownNow(); }

    private void deliverDue() {
        List<Event> due;
        long now = System.nanoTime();
        synchronized (events) {
            due = events.stream().filter(e -> e.status == Status.PENDING && e.nextAttemptNanos <= now
                    && subscriptions.containsKey(e.institution)).toList();
        }
        for (Event e : due) deliver(e);
    }

    private void deliver(Event e) {
        Subscription s = subscriptions.get(e.institution);
        long ts = Instant.now().getEpochSecond();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(s.url())).timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json")
                    .header("X-Confirma-Event-Id", e.eventId)
                    .header("X-Confirma-Timestamp", String.valueOf(ts))
                    .header("X-Confirma-Signature", "sha256=" + sign(s.secret(), ts + "." + e.body))
                    .POST(HttpRequest.BodyPublishers.ofString(e.body)).build();
            int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            e.attempts++;
            if (code >= 200 && code < 300) { e.status = Status.DELIVERED; return; }
            e.lastError = "HTTP " + code;
        } catch (Exception ex) {
            e.attempts++;
            e.lastError = ex.getClass().getSimpleName();
        }
        if (e.attempts >= maxAttempts) e.status = Status.DEAD;   // fica visível para reenvio manual
        else e.nextAttemptNanos = System.nanoTime() + baseBackoffMillis * 1_000_000L * (1L << (e.attempts - 1));
    }

    static String sign(byte[] secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) { throw new IllegalStateException(ex); }
    }
}
