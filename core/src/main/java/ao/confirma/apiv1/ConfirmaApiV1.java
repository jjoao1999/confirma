package ao.confirma.apiv1;

import ao.confirma.api.Json;
import ao.confirma.engine.Assessment;
import ao.confirma.engine.Assessment.Recommendation;
import ao.confirma.engine.Policy;
import ao.confirma.engine.RiskEngine;
import ao.confirma.engine.Signals;
import ao.confirma.engine.Signals.RecipientStatus;
import ao.confirma.engine.Signals.TransactionType;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Confirma API v1.0 (API Specification v1.0, 01/12/2026) — Java, servidor HTTP do JDK, em memória.
 * Sandbox Kianda Bank (FICTÍCIO). O Confirma avalia e recomenda; o banco autentica, decide e executa.
 *
 * Autenticação na sandbox: tokens estáticos com scopes (em produção: OAuth 2.0 Client Credentials + mTLS).
 * A instituição vem SEMPRE do token, nunca do pedido.
 */
public final class ConfirmaApiV1 {

    public static final String API_VERSION = "1.5.0-sandbox";
    static final Set<String> TYPES = Set.of("TRANSFER", "PAYMENT_REQUEST", "CARDLESS_WITHDRAWAL");
    static final Set<String> CHANNELS = Set.of("MOBILE_BANKING", "MCX_EXPRESS", "INTERNET_BANKING", "ATM", "POS", "OTHER");
    static final Set<String> INITIATIONS = Set.of("CUSTOMER_INITIATED", "THIRD_PARTY_REQUEST");
    static final Set<String> FRAUD_TYPES = Set.of("FAKE_APP_UPDATE", "SOCIAL_ENGINEERING", "PHISHING", "PAYMENT_REQUEST_SCAM",
            "FAKE_PAYMENT_PROOF", "COMMERCE_SCAM", "MISTAKEN_TRANSFER_SCAM", "ACCOUNT_TAKEOVER", "OTHER");

    /** Cliente institucional da sandbox. */
    public record Client(String institution, Set<String> scopes, int rateLimitPerMinute, boolean expired) { }

    record Tx(String sender, String recipient, double amount, Instant at) { }

    private final HttpServer http;
    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private final Map<String, Client> clients;
    private final Clock clock;
    /** Um motor por instituição: cada banco aprova a sua política (governança, Technical Architecture §18). */
    private final Map<String, RiskEngine> engines = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> policies = new ConcurrentHashMap<>();   // inst|version -> proposta/ativa
    private final AtomicLong seqPolicy = new AtomicLong();
    RiskEngine engineFor(String inst) { return engines.computeIfAbsent(inst, k -> new RiskEngine()); }
    private volatile boolean engineAvailable = true, bankSourceAvailable = true;

    // ----- armazenamento em memória, sempre com a instituição na chave (isolamento) -----
    private final Map<String, Map<String, Object>> assessments = new ConcurrentHashMap<>();   // id -> resposta (+_inst)
    private final Map<String, String> byTxRevision = new ConcurrentHashMap<>();               // inst|tx|rev -> id
    private final Map<String, String> requestHash = new ConcurrentHashMap<>();                // id -> hash do pedido
    private final Map<String, String[]> idempotency = new ConcurrentHashMap<>();              // inst|endpoint|key -> {hash, id}
    private final Map<String, List<Tx>> history = new ConcurrentHashMap<>();                  // inst|sender -> histórico
    private final List<Tx> attempts = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Tx> pendingTx = new ConcurrentHashMap<>();                     // assessment -> operação
    private final Map<String, Set<String>> devices = new ConcurrentHashMap<>();               // inst|sender -> dispositivos
    private final Map<String, RecipientStatus> recipientStatus = new ConcurrentHashMap<>();   // inst|account
    private final java.util.concurrent.atomic.AtomicLong shadowCount = new java.util.concurrent.atomic.AtomicLong();
    private final Set<String> merchants = ConcurrentHashMap.newKeySet();                      // inst|account
    private final Map<String, Map<String, Object>> reports = new ConcurrentHashMap<>();       // id -> denúncia (+_inst)
    private final Map<String, Map<String, Object>> outcomes = new ConcurrentHashMap<>();      // inst|event -> outcome
    private final List<Map<String, Object>> alerts = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Map<String, Object>> ledger = new ConcurrentHashMap<>();        // inst|payment_ref -> pagamento
    private final Map<String, Deque<Long>> rate = new ConcurrentHashMap<>();
    private final Outbox outbox = new Outbox(100, 6);                                        // ADR-012
    private final List<Map<String, Object>> notifications = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Instant> campaigns = new ConcurrentHashMap<>();                 // inst|fraud_type -> publicada em
    private final AtomicLong seqNotif = new AtomicLong(), seqCampaign = new AtomicLong();
    private final AtomicLong seqAssess = new AtomicLong(), seqReport = new AtomicLong(), seqAlert = new AtomicLong(),
            seqReq = new AtomicLong(), seqVer = new AtomicLong();

    public ConfirmaApiV1(int port, Map<String, Client> clients, Clock clock) throws IOException {
        this.clients = Map.copyOf(clients);
        this.clock = clock;
        this.http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.http.createContext("/v1/", e -> handle(new JdkExchange(e)));
        this.http.setExecutor(executor);
        seedSandbox();
    }

    /** Sem servidor próprio: o pedido chega por outro adaptador (ex.: Spring Boot) através de handle(ApiExchange). */
    public ConfirmaApiV1(Map<String, Client> clients, Clock clock) {
        this.clients = Map.copyOf(clients);
        this.clock = clock;
        this.http = null;
        seedSandbox();
    }

    public void start() { if (http != null) http.start(); }
    public void stop() { if (http != null) http.stop(0); executor.shutdownNow(); outbox.stop(); }
    /** Sandbox: o banco regista o endereço e o segredo dos seus webhooks. */
    public void registerWebhook(String institution, String url, String secret) { outbox.subscribe(institution, url, secret); }
    public Outbox outbox() { return outbox; }
    /** Só para reprodução offline (retrospetiva): corre o histórico com uma política candidata, sem passar pela consola. */
    public void usePolicyForReplay(String institution, Policy p) { engines.put(institution, new RiskEngine(p)); }
    /** O banco indica as contas de comerciantes registados (perfil MERCHANT), como faria no onboarding. */
    public void registerMerchant(String institution, String account) { merchants.add(institution + "|" + account); }
    public int port() { return http.getAddress().getPort(); }
    /** Ganchos da sandbox para testar contingência (API-T09) e fonte bancária indisponível. */
    public void setEngineAvailable(boolean b) { engineAvailable = b; }
    public void setBankSourceAvailable(boolean b) { bankSourceAvailable = b; }

    public static Map<String, Client> sandboxClients() {
        Set<String> all = Set.of("risk:evaluate", "risk:read", "recipients:read", "fraud:write", "payments:verify",
                "transactions:write", "alerts:read", "notifications:read");
        return Map.of(
                "sandbox-kianda", new Client("KIANDA_BANK", all, 600, false),
                "sandbox-kianda-readonly", new Client("KIANDA_BANK", Set.of("risk:read"), 600, false),
                "sandbox-kianda-limited", new Client("KIANDA_BANK", all, 3, false),
                "sandbox-kianda-expired", new Client("KIANDA_BANK", all, 600, true),
                "sandbox-mulemba", new Client("BANCO_MULEMBA", all, 600, false));
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8081;
        ConfirmaApiV1 api = new ConfirmaApiV1(port, sandboxClients(), Clock.systemDefaultZone());
        api.start();
        System.out.println("Confirma API " + API_VERSION + " em http://127.0.0.1:" + api.port() + "/v1 (sandbox Kianda Bank, fictício)");
        System.out.println("Token: Authorization: Bearer sandbox-kianda");
    }

    /** Dados sintéticos: ACC-001 com média mensal de 25.800 Kz (Database Spec §09); ACC-2048 com incidente confirmado. */
    private void seedSandbox() {
        String k = "KIANDA_BANK|";
        Instant now = clock.instant();
        List<Tx> h = new ArrayList<>();
        double[] monthly = {22_000, 28_000, 24_000, 30_000, 25_000};
        for (int m = 0; m < monthly.length; m++)
            h.add(new Tx("ACC-001", m % 2 == 0 ? "ACC-002" : "ACC-003", monthly[m], now.minus(Duration.ofDays(30L * (5 - m)))));
        history.put(k + "ACC-001", Collections.synchronizedList(h));
        devices.put(k + "ACC-001", ConcurrentHashMap.newKeySet());
        devices.get(k + "ACC-001").add("DEV-001");
        recipientStatus.put(k + "ACC-2048", RecipientStatus.CONFIRMED_INCIDENT);
        for (String rep : List.of("REP-SEED-1", "REP-SEED-2")) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("_inst", "KIANDA_BANK"); r.put("report_id", rep); r.put("reported_account_id", "ACC-2048");
            r.put("transaction_id", "TX-SEED-" + rep); r.put("fraud_type", "SOCIAL_ENGINEERING");
            r.put("status", "RECEIVED"); r.put("verification_status", "CORROBORATED");
            reports.put(rep, r);
        }
        merchants.add(k + "ACC-LOJA-01");
        ledger.put(k + "PAY-008421", Map.of("recipient_id", "ACC-002", "amount", 85_000.0, "status", "CREDITED"));
        ledger.put(k + "PAY-008422", Map.of("recipient_id", "ACC-002", "amount", 35_700.0, "status", "PENDING"));
    }

    // =================================================================================================
    /** Ponto de entrada único, comum a todos os adaptadores HTTP. */
    public void handle(ApiExchange ex) throws IOException {
        String requestId = "REQ-" + String.format("%06d", seqReq.incrementAndGet());
        String corr = ex.header("X-Correlation-ID");
        if (corr != null) ex.setHeader("X-Correlation-ID", corr);
        ex.setHeader("X-Request-ID", requestId);
        try {
            String path = ex.path(), method = ex.method();
            if (path.equals("/v1/health") && method.equals("GET")) {
                send(ex, engineAvailable ? 200 : 503, Map.of("status", engineAvailable ? "OK" : "DEGRADED",
                        "engine", engineAvailable ? "AVAILABLE" : "UNAVAILABLE",
                        "policy_version", RiskEngine.POLICY_VERSION, "api_version", API_VERSION));   // política base; a ativa de cada banco está na consola
                return;
            }
            String[] p = path.substring(4).split("/");   // depois de "/v1/"
            if (p.length > 1 && p[0].equals("console")) { handleConsole(ex, method, p, requestId); return; }
            Route r = route(method, p);
            if (r == null) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, requestId, false); return; }
            Client c = auth(ex, r.scope, requestId);
            if (c == null) return;
            if (!allowRate(c, r.name)) {
                ex.setHeader("Retry-After", "60");
                error(ex, 429, "RATE_LIMIT_EXCEEDED", "Limite de pedidos excedido.", null, requestId, true);
                return;
            }
            Map<String, Object> body = null;
            if (method.equals("POST")) {
                String raw = new String(ex.body(), StandardCharsets.UTF_8);
                try {
                    if (!(Json.parse(raw) instanceof Map<?, ?> m)) throw new IllegalArgumentException();
                    @SuppressWarnings("unchecked") Map<String, Object> mm = (Map<String, Object>) m;
                    body = mm;
                } catch (RuntimeException e) {
                    error(ex, 400, "INVALID_REQUEST", "Pedido JSON inválido.", null, requestId, false);
                    return;
                }
            }
            switch (r.name) {
                case "evaluate" -> evaluate(ex, c, body, requestId);
                case "assessment" -> getAssessment(ex, c, p[1], requestId);
                case "recipient" -> recipientRisk(ex, c, p[1]);
                case "outcomes" -> outcome(ex, c, body, requestId);
                case "verify" -> verify(ex, c, body, requestId);
                case "report" -> report(ex, c, body, requestId);
                case "report-in-app" -> reportInApp(ex, c, body, requestId);
                case "report-get" -> getReport(ex, c, p[2], requestId);
                case "alerts" -> listAlerts(ex, c);
                case "notifications" -> listNotifications(ex, c);
                default -> error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, requestId, false);
            }
        } catch (RuntimeException e) {
            error(ex, 500, "INTERNAL_ERROR", "Erro interno.", null, requestId, true);   // sem detalhes internos
        } finally {
            ex.close();
        }
    }

    record Route(String name, String scope) { }

    static Route route(String m, String[] p) {
        String j = String.join("/", p);
        if (m.equals("POST") && j.equals("risk/evaluate")) return new Route("evaluate", "risk:evaluate");
        if (m.equals("GET") && p.length == 2 && p[0].equals("assessments")) return new Route("assessment", "risk:read");
        if (m.equals("GET") && p.length == 3 && p[0].equals("recipients") && p[2].equals("risk")) return new Route("recipient", "recipients:read");
        if (m.equals("POST") && j.equals("transactions/outcomes")) return new Route("outcomes", "transactions:write");
        if (m.equals("POST") && j.equals("payments/verify")) return new Route("verify", "payments:verify");
        if (m.equals("POST") && j.equals("fraud/reports")) return new Route("report", "fraud:write");
        if (m.equals("POST") && j.equals("fraud/reports/in-app")) return new Route("report-in-app", "fraud:write");
        if (m.equals("GET") && p.length == 3 && p[0].equals("fraud") && p[1].equals("reports")) return new Route("report-get", "fraud:write");
        if (m.equals("GET") && j.equals("alerts")) return new Route("alerts", "alerts:read");
        if (m.equals("GET") && j.equals("notifications")) return new Route("notifications", "notifications:read");
        return null;
    }

    private Client auth(ApiExchange ex, String scope, String reqId) throws IOException {
        String h = ex.header("Authorization");
        Client c = h != null && h.startsWith("Bearer ") ? clients.get(h.substring(7).trim()) : null;
        if (c == null || c.expired()) { error(ex, 401, "INVALID_TOKEN", "Token inválido ou expirado.", null, reqId, false); return null; }
        if (!c.scopes().contains(scope)) { error(ex, 403, "INSUFFICIENT_PERMISSIONS", "Permissão insuficiente: " + scope + ".", null, reqId, false); return null; }
        return c;
    }

    private boolean allowRate(Client c, String endpoint) {
        Deque<Long> q = rate.computeIfAbsent(c.institution() + "|" + c.rateLimitPerMinute() + "|" + endpoint, k -> new ArrayDeque<>());
        long now = System.nanoTime();
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > 60_000_000_000L) q.pollFirst();
            if (q.size() >= c.rateLimitPerMinute()) return false;
            q.addLast(now);
            return true;
        }
    }

    // ===================================== POST /v1/risk/evaluate =====================================
    private void evaluate(ApiExchange ex, Client c, Map<String, Object> b, String reqId) throws IOException {
        long t0 = System.nanoTime();
        String inst = c.institution();
        // ---- validação (422) ----
        for (String f : List.of("transaction_id", "sender_id", "recipient_id", "currency", "channel", "transaction_type",
                "initiation_type", "timestamp"))
            if (!(b.get(f) instanceof String s) || s.isBlank()) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: " + f + ".", f, reqId, false); return; }
        if (!(b.get("transaction_revision") instanceof Number rev) || rev.intValue() < 1) { error(ex, 422, "MISSING_FIELD", "transaction_revision deve ser um inteiro >= 1.", "transaction_revision", reqId, false); return; }
        if (!(b.get("amount") instanceof Number amt) || amt.doubleValue() <= 0) { error(ex, 422, "INVALID_TRANSACTION_AMOUNT", "O montante deve ser superior a zero.", "amount", reqId, false); return; }
        if (!"AOA".equals(b.get("currency"))) { error(ex, 422, "INVALID_CURRENCY", "Moeda não suportada.", "currency", reqId, false); return; }
        if (!TYPES.contains(b.get("transaction_type"))) { error(ex, 422, "INVALID_TRANSACTION_TYPE", "Tipo inválido.", "transaction_type", reqId, false); return; }
        if (!CHANNELS.contains(b.get("channel"))) { error(ex, 422, "INVALID_CHANNEL", "Canal inválido.", "channel", reqId, false); return; }
        if (!INITIATIONS.contains(b.get("initiation_type"))) { error(ex, 422, "INVALID_INITIATION_TYPE", "Tipo de iniciação inválido.", "initiation_type", reqId, false); return; }
        Instant ts;
        try { ts = OffsetDateTime.parse((String) b.get("timestamp")).toInstant(); }
        catch (DateTimeException e) { error(ex, 422, "INVALID_TIMESTAMP", "Data e hora inválidas (ISO 8601).", "timestamp", reqId, false); return; }

        // Modo sombra: o banco envia tráfego real, o Confirma avalia e regista, mas nada chega ao cliente nem ao analista.
        String mode = ex.header("X-Confirma-Mode");
        if (mode != null && !Set.of("LIVE", "SHADOW").contains(mode.toUpperCase())) { error(ex, 422, "INVALID_MODE", "X-Confirma-Mode: LIVE ou SHADOW.", "X-Confirma-Mode", reqId, false); return; }
        boolean shadow = mode != null && mode.equalsIgnoreCase("SHADOW");

        String txId = (String) b.get("transaction_id");
        int revision = rev.intValue();
        String hash = canonical(b);

        // ---- idempotência (API-T07, T08, T17) ----
        String key = ex.header("Idempotency-Key");
        String idemKey = key == null ? null : inst + "|evaluate|" + key;
        String txKey = inst + "|" + txId + "|" + revision;
        synchronized (this) {
            if (idemKey != null && idempotency.containsKey(idemKey)) {
                String[] prev = idempotency.get(idemKey);
                if (!prev[0].equals(hash)) { error(ex, 409, "IDEMPOTENCY_CONFLICT", "A mesma Idempotency-Key foi usada com dados diferentes.", null, reqId, false); return; }
                send(ex, 200, publicView(assessments.get(prev[1])));
                return;
            }
            if (byTxRevision.containsKey(txKey)) {        // a mesma revisão é imutável (RN-014)
                String id = byTxRevision.get(txKey);
                if (!requestHash.get(id).equals(hash)) { error(ex, 409, "REVISION_CONFLICT", "Alteração de montante ou destinatário exige nova transaction_revision.", "transaction_revision", reqId, false); return; }
                if (idemKey != null) idempotency.put(idemKey, new String[]{hash, id});
                send(ex, 200, publicView(assessments.get(id)));
                return;
            }
            // ---- contingência (API-T09): nunca devolver ALLOW artificialmente ----
            if (!engineAvailable) { error(ex, 503, "ENGINE_UNAVAILABLE", "Motor indisponível. Aplique a política de contingência do banco.", null, reqId, true); return; }

            Signals s = buildSignals(inst, b, txId, amt.doubleValue(), ts);
            Assessment a = engineFor(inst).evaluate(s);
            String id = "CFM-" + String.format("%06d", seqAssess.incrementAndGet());
            Map<String, Object> out = response(id, txId, revision, a, (String) b.get("transaction_type"), ts);
            out.put("mode", shadow ? "SHADOW" : "LIVE");
            out.put("_signals", s);   // guardado para pré-visualizar o impacto de uma nova política (nunca sai na resposta)
            if (shadow) out.put("presentation", null);   // em sombra o banco não mostra nada ao cliente
            out.put("processing_time_ms", (System.nanoTime() - t0) / 1_000_000);
            out.put("_inst", inst);
            out.put("_recipient", b.get("recipient_id"));
            out.put("_sender", b.get("sender_id"));
            out.put("_tx_at", ts.toString());
            assessments.put(id, out);
            byTxRevision.put(txKey, id);
            requestHash.put(id, hash);
            if (idemKey != null) idempotency.put(idemKey, new String[]{hash, id});
            // A tentativa conta para os padrões de receção; o histórico do cliente só muda quando o banco
            // comunica a execução em /transactions/outcomes (uma burla travada não torna o burlão "conhecido").
            Tx tx = new Tx((String) b.get("sender_id"), (String) b.get("recipient_id"), amt.doubleValue(), ts);
            attempts.add(tx);
            pendingTx.put(id, tx);
            if (shadow) { shadowCount.incrementAndGet(); send(ex, 200, publicView(out)); return; }
            if (a.recommendation() == Recommendation.REVIEW || (a.recommendation() == Recommendation.WARN
                    && a.recipientScore() >= 15)) createAlert(inst, id, txId, a);
            String sender = (String) b.get("sender_id");
            if ("DEVICE_COMPROMISED_REVIEW".equals(a.precedenceRule()))
                notify(inst, "SECURITY_ALERT", "HIGH", "Alerta de segurança", a.customerMessage(), "CUSTOMER", sender, txId);
            if ("PAYMENT_REQUEST".equals(b.get("transaction_type")))
                notify(inst, "PAYMENT_REQUEST", "MEDIUM", "Pedido de pagamento",
                        "Pedido de pagamento de " + kz(amt.doubleValue()) + ". Se aceitar, o dinheiro sai da sua conta: não é um recebimento.",
                        "CUSTOMER", sender, txId);
            send(ex, 200, publicView(out));
        }
    }

    @SuppressWarnings("unchecked")
    private Signals buildSignals(String inst, Map<String, Object> b, String txId, double amount, Instant ts) {
        String sender = (String) b.get("sender_id"), recipient = (String) b.get("recipient_id");
        Map<String, Object> ctx = b.get("context") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        Map<String, Object> dev = ctx.get("device_signals") instanceof Map<?, ?> d ? (Map<String, Object>) d : Map.of();
        List<Tx> h = new ArrayList<>(history.getOrDefault(inst + "|" + sender, List.of()));
        Double habitual = h.isEmpty() ? null : h.stream().mapToDouble(Tx::amount).average().orElse(0);
        Boolean known = Boolean.FALSE.equals(ctx.get("recipient_resolved")) ? null
                : h.stream().anyMatch(t -> t.recipient().equals(recipient));
        long lastHour = h.stream().filter(t -> t.at().isAfter(ts.minus(Duration.ofHours(1)))).count();
        Boolean newDevice = null;
        if (ctx.get("device_reference") instanceof String d) {
            Set<String> ds = devices.computeIfAbsent(inst + "|" + sender, k -> ConcurrentHashMap.newKeySet());
            newDevice = !ds.isEmpty() && !ds.contains(d);
            ds.add(d);
        }
        Boolean empties = ctx.get("balance_ratio") instanceof Number r ? r.doubleValue() >= 0.8 : null;
        int hour = ts.atZone(ZoneOffset.ofHours(1)).getHour();   // hora de Angola (WAT)
        RecipientStatus st = recipientStatus.getOrDefault(inst + "|" + recipient, RecipientStatus.NO_KNOWN_INDICATORS);
        int corroborated = (int) reports.values().stream().filter(r -> inst.equals(r.get("_inst"))
                && recipient.equals(r.get("reported_account_id")) && "CORROBORATED".equals(r.get("verification_status"))).count();
        int linkedApp = (int) reports.values().stream().filter(r -> inst.equals(r.get("_inst")) && recipient.equals(r.get("reported_account_id"))
                && "IN_APP".equals(r.get("source")) && !"DISMISSED".equals(r.get("verification_status"))
                && Instant.parse((String) r.get("created_at")).isAfter(ts.minus(Duration.ofHours(72)))).count();
        if (linkedApp > 0 && ESTABLISHED_PROTECTION && established(inst, recipient)) linkedApp = 0;   // conta estabelecida: só o analista decide
        long newSenders24h;
        synchronized (attempts) {
            newSenders24h = attempts.stream().filter(t -> t.recipient().equals(recipient)
                    && t.at().isAfter(ts.minus(Duration.ofHours(24)))).map(Tx::sender).distinct().count();
        }
        return Signals.builder(txId)
                .type(TransactionType.valueOf((String) b.get("transaction_type")))
                .amount(amount).habitualAmount(habitual)
                .newDeviceOrCredentials(newDevice).atypicalFrequency(lastHour >= 5)
                .inCall(bool(dev.get("in_call"))).remoteAccess(bool(dev.get("remote_access")))
                .screenOverlay(bool(dev.get("screen_overlay"))).sideloadedApp(bool(dev.get("sideloaded_app")))
                .requestedByThirdParty("THIRD_PARTY_REQUEST".equals(b.get("initiation_type")))
                .nearlyEmptiesAccount(empties).atypicalHour(hour < 5)
                .knownRecipient(known).recipientStatus(st).corroboratedReports(corroborated)
                .receivingSpike(newSenders24h >= 5).merchantProfile(merchants.contains(inst + "|" + recipient)).linkedAppReports(linkedApp)
                .build();
    }

    static Boolean bool(Object o) { return o instanceof Boolean b ? b : null; }

    private Map<String, Object> response(String id, String txId, int rev, Assessment a, String type, Instant ts) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("assessment_id", id);
        o.put("transaction_id", txId);
        o.put("transaction_revision", rev);
        o.put("status", "ASSESSED");
        o.put("risk_score", a.riskScore());
        o.put("risk_level", a.riskLevel().name());
        o.put("recommendation", a.recommendation().name());
        o.put("intelligence", Map.of("sender", a.senderScore(), "transaction", a.transactionScore(), "recipient", a.recipientScore()));
        o.put("risk_factors", a.riskFactors().stream().map(Assessment.Factor::code).toList());
        o.put("risk_factor_details", a.riskFactors().stream().map(f -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", f.code()); m.put("pillar", f.pillar().name()); m.put("points", f.points()); m.put("description", f.description());
            return m;
        }).toList());
        o.put("precedence_rule", a.precedenceRule());
        Map<String, Object> dq = new LinkedHashMap<>();
        dq.put("required_fields_complete", a.recommendation() != Recommendation.UNDETERMINED);
        dq.put("unknown_signals", a.missingSignals());
        o.put("data_quality", dq);
        // Smart Authorization: a direção do dinheiro é explícita mesmo com risco baixo (spec §10)
        Map<String, Object> pres = new LinkedHashMap<>();
        boolean request = type.equals("PAYMENT_REQUEST");
        pres.put("operation_direction", "OUTGOING");
        pres.put("operation_label", type);
        pres.put("warning_code", request ? "PAYMENT_NOT_RECEIPT" : a.riskFactors().isEmpty() || a.recommendation() == Recommendation.ALLOW
                ? null : a.riskFactors().stream().max(Comparator.comparingInt(Assessment.Factor::points)).get().code());
        pres.put("confirmation_action", request ? "PAY" : "TRANSFER");
        pres.put("customer_message", a.customerMessage());
        o.put("presentation", pres);
        o.put("policy_version", a.policyVersion());
        o.put("assessed_at", clock.instant().toString());
        o.put("expires_at", clock.instant().plus(Duration.ofMinutes(5)).toString());
        return o;
    }

    /** Comerciante registado, ou pelo menos 8 pagadores diferentes com pagamentos executados há 14 dias ou mais. */
    public static boolean ESTABLISHED_PROTECTION = Boolean.parseBoolean(System.getProperty("confirma.protecaoEstabelecida", "true"));
    static final int ESTABLISHED_MIN_PAYERS = 8;
    boolean established(String inst, String acc) {
        if (merchants.contains(inst + "|" + acc)) return true;
        if (REACTIVATION_CHECK && reactivated(acc)) return false;   // v1.6: conta parada que "acorda" não é uma conta estabelecida
        Instant limit = clock.instant().minus(Duration.ofDays(14));
        long payers = history.entrySet().stream().filter(e -> e.getKey().startsWith(inst + "|"))
                .filter(e -> { synchronized (e.getValue()) { return e.getValue().stream().anyMatch(t -> t.recipient().equals(acc) && t.at().isBefore(limit)); } })
                .count();
        return payers >= ESTABLISHED_MIN_PAYERS;
    }

    /** v1.6 (experimental, desligado): a conta voltou a receber nos últimos 7 dias depois de 30 dias ou mais sem receber nada.
     *  Na retrospetiva ganhou 0 a 3 pontos nas contas-mula antigas e avisou 2 a 3 vendedores sazonais legítimos: fica desligado
     *  até haver dados reais sobre contas antigas. */
    public static boolean REACTIVATION_CHECK = Boolean.parseBoolean(System.getProperty("confirma.contaReativada", "false"));
    static final int DORMANT_DAYS = 30, RECENT_DAYS = 7;
    boolean reactivated(String acc) {
        Instant now = clock.instant(), recentFrom = now.minus(Duration.ofDays(RECENT_DAYS));
        Instant lastBefore = null; boolean recent = false, any = false;
        synchronized (attempts) {
            for (Tx t : attempts) {
                if (!t.recipient().equals(acc) || t.at().isAfter(now)) continue;
                if (!t.at().isBefore(recentFrom)) recent = true;
                else { any = true; if (lastBefore == null || t.at().isAfter(lastBefore)) lastBefore = t.at(); }
            }
        }
        return recent && any && lastBefore.isBefore(recentFrom.minus(Duration.ofDays(DORMANT_DAYS)));
    }

    private void createReportAlert(String inst, String acc, long reports, boolean merchant) {
        Map<String, Object> al = new LinkedHashMap<>();
        al.put("_inst", inst);
        al.put("alert_id", "ALT-" + String.format("%06d", seqAlert.incrementAndGet()));
        al.put("recipient_id", acc);
        al.put("priority", "MEDIUM");
        al.put("status", "OPEN");
        al.put("alert_type", "REPORTS_ON_ESTABLISHED_ACCOUNT");
        al.put("reason", (merchant ? "Comerciante registado" : "Conta com muitos pagadores habituais") + " com " + reports
                + " denúncias. As denúncias não pontuam até um analista decidir: abrir caso e confirmar, ou arquivar.");
        al.put("created_at", clock.instant().toString());
        alerts.add(al);
        outbox.record(inst, "risk.alert.created", Map.of("alert_id", al.get("alert_id"), "recipient_id", acc,
                "priority", "MEDIUM", "alert_type", "REPORTS_ON_ESTABLISHED_ACCOUNT"), clock.instant());
    }

    private void createAlert(String inst, String assessmentId, String txId, Assessment a) {
        Map<String, Object> al = new LinkedHashMap<>();
        al.put("_inst", inst);
        al.put("alert_id", "ALT-" + String.format("%06d", seqAlert.incrementAndGet()));
        al.put("assessment_id", assessmentId);
        al.put("transaction_id", txId);
        al.put("priority", a.recommendation() == Recommendation.REVIEW ? "HIGH" : "MEDIUM");
        al.put("status", "OPEN");
        al.put("alert_type", a.precedenceRule() != null && a.precedenceRule().startsWith("DEVICE") ? "DEVICE_COMPROMISE" : "TRANSACTION_RISK");
        al.put("created_at", clock.instant().toString());
        alerts.add(al);
        outbox.record(inst, "risk.alert.created", Map.of("alert_id", al.get("alert_id"), "assessment_id", assessmentId,
                "priority", al.get("priority"), "alert_type", al.get("alert_type")), clock.instant());
    }

    private void getAssessment(ApiExchange ex, Client c, String id, String reqId) throws IOException {
        Map<String, Object> a = assessments.get(id);
        if (a == null || !c.institution().equals(a.get("_inst"))) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false); return; }
        send(ex, 200, publicView(a));   // consulta histórica sem recalcular
    }

    // ===================================== recipients/{id}/risk =====================================
    private void recipientRisk(ApiExchange ex, Client c, String id) throws IOException {
        String inst = c.institution();
        RecipientStatus st = recipientStatus.getOrDefault(inst + "|" + id, RecipientStatus.NO_KNOWN_INDICATORS);
        long corr = reports.values().stream().filter(r -> inst.equals(r.get("_inst")) && id.equals(r.get("reported_account_id"))
                && "CORROBORATED".equals(r.get("verification_status"))).count();
        List<String> ind = new ArrayList<>();
        if (corr >= 2) ind.add("CORROBORATED_REPORTS");
        if (st == RecipientStatus.CONFIRMED_INCIDENT) ind.add("RELEVANT_CONFIRMED_INCIDENT");
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("recipient_id", id);
        o.put("profile_status", st.name());
        o.put("risk_indicators", ind);
        o.put("data_scope", "INSTITUTION_ONLY");
        o.put("data_quality", st == RecipientStatus.NO_KNOWN_INDICATORS && corr == 0 ? "NO_KNOWN_INDICATORS" : "SUFFICIENT");
        o.put("last_evaluated_at", clock.instant().toString());
        send(ex, 200, o);   // não é lista pública de suspeitos: não devolve denunciantes nem identidades
    }

    // ===================================== transactions/outcomes =====================================
    private void outcome(ApiExchange ex, Client c, Map<String, Object> b, String reqId) throws IOException {
        for (String f : List.of("transaction_id", "assessment_id", "bank_decision", "transaction_status", "event_id", "timestamp"))
            if (!(b.get(f) instanceof String s) || s.isBlank()) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: " + f + ".", f, reqId, false); return; }
        Map<String, Object> a = assessments.get((String) b.get("assessment_id"));
        if (a == null || !c.institution().equals(a.get("_inst"))) { error(ex, 404, "RESOURCE_NOT_FOUND", "Avaliação indisponível.", "assessment_id", reqId, false); return; }
        if (!Set.of("APPROVE", "DECLINE", "HOLD").contains(b.get("bank_decision"))) { error(ex, 422, "INVALID_BANK_DECISION", "bank_decision: APPROVE, DECLINE ou HOLD.", "bank_decision", reqId, false); return; }
        Object fc = b.get("fraud_classification");
        if (fc != null && !Set.of("CONFIRMED", "SUSPECTED", "INCONCLUSIVE", "LEGITIMATE").contains(fc)) { error(ex, 422, "INVALID_FRAUD_CLASSIFICATION", "fraud_classification inválida.", "fraud_classification", reqId, false); return; }
        String key = c.institution() + "|" + b.get("event_id");
        Map<String, Object> o = new LinkedHashMap<>(b);
        o.put("received_at", clock.instant().toString());
        o.put("_inst", c.institution());
        Map<String, Object> prev = outcomes.putIfAbsent(key, o);   // evento repetido não duplica (API-T18)
        if (prev == null && "EXECUTED".equals(b.get("transaction_status")) && pendingTx.containsKey(b.get("assessment_id"))) {
            Tx tx = pendingTx.remove(b.get("assessment_id"));
            history.computeIfAbsent(c.institution() + "|" + tx.sender(), k -> Collections.synchronizedList(new ArrayList<>())).add(tx);
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("event_id", b.get("event_id"));
        resp.put("status", prev == null ? "RECORDED" : "DUPLICATE_IGNORED");
        send(ex, prev == null ? 201 : 200, resp);
    }

    // ===================================== payments/verify =====================================
    private void verify(ApiExchange ex, Client c, Map<String, Object> b, String reqId) throws IOException {
        if (!(b.get("payment_reference") instanceof String ref)) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: payment_reference.", "payment_reference", reqId, false); return; }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("verification_id", "VER-" + String.format("%06d", seqVer.incrementAndGet()));
        o.put("currency", "AOA");
        if (!bankSourceAvailable) {          // só CREDITED com confirmação bancária (API-T15)
            o.put("payment_status", "UNVERIFIED");
            o.put("source", "BANK_SOURCE_UNAVAILABLE");
        } else {
            Map<String, Object> p = ledger.get(c.institution() + "|" + ref);
            if (p == null) {
                o.put("payment_status", "NOT_FOUND");
                o.put("source", "BANK_CONFIRMED");
            } else {
                o.put("payment_status", p.get("status"));
                o.put("amount_match", b.get("expected_amount") instanceof Number n && n.doubleValue() == (double) p.get("amount"));
                o.put("recipient_match", p.get("recipient_id").equals(b.get("recipient_id")));
                o.put("verified_amount", p.get("amount"));
                o.put("source", "BANK_CONFIRMED");
            }
        }
        o.put("verified_at", clock.instant().toString());
        send(ex, 200, o);
    }

    // ===================================== fraud/reports =====================================
    private void report(ApiExchange ex, Client c, Map<String, Object> b, String reqId) throws IOException {
        if (!(b.get("reported_account_id") instanceof String acc)) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: reported_account_id.", "reported_account_id", reqId, false); return; }
        if (!FRAUD_TYPES.contains(b.get("fraud_type"))) { error(ex, 422, "INVALID_FRAUD_TYPE", "fraud_type inválido.", "fraud_type", reqId, false); return; }
        send(ex, 201, publicView(storeReport(c.institution(), b, acc, Map.of())));
    }

    /** Guarda uma denúncia e aplica a corroboração. Usado pela denúncia do banco e pelo botão Denunciar na app. */
    private Map<String, Object> storeReport(String inst, Map<String, Object> b, String acc, Map<String, Object> extra) {
        Map<String, Object> r;
        synchronized (this) {
            r = new LinkedHashMap<>();
            r.put("_inst", inst);
            r.put("report_id", "FRD-" + String.format("%06d", seqReport.incrementAndGet()));
            r.put("external_report_id", b.get("external_report_id"));
            r.put("transaction_id", b.get("transaction_id"));
            r.put("reported_account_id", acc);
            r.put("fraud_type", b.get("fraud_type"));
            r.put("source", b.get("source"));
            r.put("status", "RECEIVED");
            r.put("verification_status", "UNVERIFIED");   // denúncia não verificada não é prova (RN-007, API-T16)
            r.put("created_at", clock.instant().toString());
            r.putAll(extra);
            reports.put((String) r.get("report_id"), r);
            // Corroboração: 2+ denúncias sobre a mesma conta, de operações diferentes -> FLAGGED (nunca "fraude confirmada")
            List<Map<String, Object>> same = reports.values().stream().filter(x -> inst.equals(x.get("_inst"))
                    && acc.equals(x.get("reported_account_id"))).toList();
            long distinctTx = same.stream().map(x -> String.valueOf(x.get("transaction_id"))).distinct().count();
            if (distinctTx >= 2 && ESTABLISHED_PROTECTION && established(inst, acc)) {
                // Conta com relação estabelecida (comerciante registado ou muitos pagadores habituais): as denúncias
                // não pontuam sozinhas. Vão para um analista, que confirma (corrobora) ou arquiva. Protege lojas e
                // pessoas conhecidas de compradores insatisfeitos e de denúncias em massa.
                for (Map<String, Object> x : same)
                    if ("UNVERIFIED".equals(x.get("verification_status"))) x.put("verification_status", "PENDING_ANALYST_REVIEW");
                boolean open = alerts.stream().anyMatch(al -> inst.equals(al.get("_inst")) && acc.equals(al.get("recipient_id"))
                        && "REPORTS_ON_ESTABLISHED_ACCOUNT".equals(al.get("alert_type")) && !"CLOSED".equals(al.get("status")));
                if (!open) createReportAlert(inst, acc, distinctTx, merchants.contains(inst + "|" + acc));
            } else if (distinctTx >= 2) {
                for (Map<String, Object> x : same)
                    if (!"CORROBORATED".equals(x.put("verification_status", "CORROBORATED")))
                        outbox.record(inst, "fraud.report.updated", Map.of("report_id", x.get("report_id"), "verification_status", "CORROBORATED"), clock.instant());
                RecipientStatus before = recipientStatus.getOrDefault(inst + "|" + acc, RecipientStatus.NO_KNOWN_INDICATORS);
                RecipientStatus after = recipientStatus.merge(inst + "|" + acc, RecipientStatus.FLAGGED,
                        (old, nw) -> old.ordinal() >= nw.ordinal() ? old : nw);
                if (before != after) outbox.record(inst, "recipient.risk.updated", Map.of("recipient_id", acc, "profile_status", after.name()), clock.instant());
            }
            detectCampaign(inst, (String) b.get("fraud_type"));
        }
        return r;
    }

    // ===================================== fraud/reports/in-app =====================================
    /**
     * Botão "Denunciar" na app do banco. O cliente não escreve a conta: parte de uma operação que ele próprio fez,
     * e o Confirma tira daí o destinatário e a operação. Assim a denúncia chega em minutos, ligada a um pagamento real,
     * e ninguém consegue denunciar uma conta qualquer por vingança.
     */
    private void reportInApp(ApiExchange ex, Client c, Map<String, Object> b, String reqId) throws IOException {
        String inst = c.institution();
        if (!(b.get("assessment_id") instanceof String aid)) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: assessment_id.", "assessment_id", reqId, false); return; }
        if (!FRAUD_TYPES.contains(b.get("fraud_type"))) { error(ex, 422, "INVALID_FRAUD_TYPE", "fraud_type inválido.", "fraud_type", reqId, false); return; }
        Map<String, Object> a = assessments.get(aid);
        if (a == null || !inst.equals(a.get("_inst"))) { error(ex, 404, "RESOURCE_NOT_FOUND", "Operação não encontrada.", "assessment_id", reqId, false); return; }
        Instant txAt = Instant.parse(String.valueOf(a.get("_tx_at")));
        long minutes = Duration.between(txAt, clock.instant()).toMinutes();
        if (minutes > 30L * 24 * 60) { error(ex, 422, "REPORT_WINDOW_EXPIRED", "Esta operação tem mais de 30 dias. Contacte o seu banco pelos canais oficiais.", "assessment_id", reqId, false); return; }
        Map<String, Object> existing;
        synchronized (this) {
            existing = reports.values().stream().filter(r -> inst.equals(r.get("_inst")) && aid.equals(r.get("assessment_id"))).findFirst().orElse(null);
            if (existing == null) {
                Map<String, Object> rb = new LinkedHashMap<>();
                rb.put("transaction_id", a.get("transaction_id")); rb.put("fraud_type", b.get("fraud_type")); rb.put("source", "IN_APP");
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("assessment_id", aid);
                extra.put("linked_to_transaction", true);
                extra.put("minutes_since_transaction", Math.max(0, minutes));
                extra.put("_reporter", a.get("_sender"));
                existing = storeReport(inst, rb, (String) a.get("_recipient"), extra);
                notify(inst, "REPORT_RECEIVED", "MEDIUM", "Denúncia recebida",
                        "Recebemos a sua denúncia e já estamos a proteger outros clientes. Para tentar recuperar o dinheiro, contacte o seu banco pelos canais oficiais. Nunca partilhe códigos com quem lhe ligar a oferecer ajuda.",
                        "CUSTOMER", (String) a.get("_sender"), (String) a.get("transaction_id"));
            } else { send(ex, 200, Map.of("status", "ALREADY_REPORTED", "report", publicView(existing))); return; }
        }
        send(ex, 201, publicView(existing));
    }

    private void getReport(ApiExchange ex, Client c, String id, String reqId) throws IOException {
        Map<String, Object> r = reports.get(id);
        if (r == null || !c.institution().equals(r.get("_inst"))) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false); return; }
        send(ex, 200, publicView(r));
    }

    // ===================================== alerts =====================================
    private void listAlerts(ApiExchange ex, Client c) throws IOException {
        Map<String, String> q = query(ex.rawQuery());
        int limit = Math.min(100, Math.max(1, Integer.parseInt(q.getOrDefault("limit", "20"))));
        int start = q.containsKey("cursor") ? Integer.parseInt(q.get("cursor")) : 0;
        List<Map<String, Object>> mine;
        synchronized (alerts) {
            mine = alerts.stream().filter(a -> c.institution().equals(a.get("_inst")))
                    .filter(a -> !q.containsKey("status") || q.get("status").equals(a.get("status")))
                    .filter(a -> !q.containsKey("priority") || q.get("priority").equals(a.get("priority")))
                    .toList();
        }
        List<Object> page = mine.stream().skip(start).limit(limit).map(a -> (Object) publicView(a)).toList();
        boolean more = start + limit < mine.size();
        Map<String, Object> pag = new LinkedHashMap<>();
        pag.put("has_more", more);
        pag.put("next_cursor", more ? String.valueOf(start + limit) : null);
        send(ex, 200, Map.of("data", page, "pagination", pag));
    }

    // ===================================== Smart Notifications e campanhas =====================================
    /** O Confirma recomenda o conteúdo; o banco aprova e entrega pelo seu canal autenticado (Risk Engine Spec §11). */
    private void notify(String inst, String type, String priority, String title, String message, String scope, String customer, String txId) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("_inst", inst);
        n.put("notification_id", "NTF-" + String.format("%06d", seqNotif.incrementAndGet()));
        n.put("notification_type", type);
        n.put("priority", priority);
        n.put("title", title);
        n.put("message", message);
        n.put("target_scope", scope);
        n.put("target_customer_id", customer);
        n.put("transaction_id", txId);
        n.put("status", "READY_FOR_DELIVERY");
        n.put("created_at", clock.instant().toString());
        notifications.add(n);
        outbox.record(inst, "notification.ready", Map.of("notification_id", n.get("notification_id"), "notification_type", type), clock.instant());
    }

    static final Map<String, String> CAMPAIGN_MESSAGES = Map.of(
            "FAKE_APP_UPDATE", "Há uma vaga de mensagens falsas a pedir para atualizar o Multicaixa Express. O seu banco e o MCX Express nunca pedem atualizações por notificação ou link.",
            "SOCIAL_ENGINEERING", "Há uma vaga de chamadas falsas em nome do banco. O seu banco nunca lhe pede códigos nem transferências por chamada.",
            "PAYMENT_REQUEST_SCAM", "Há uma vaga de pedidos de pagamento disfarçados de recebimento. Antes de autorizar, confirme se o dinheiro sai da sua conta.",
            "PHISHING", "Há uma vaga de links falsos a imitar o banco. Não introduza códigos nem dados em páginas que recebeu por mensagem.");

    /** 10 ou mais denúncias do mesmo tipo em 6 horas -> campanha (uma por tipo em cada 6 horas). */
    private void detectCampaign(String inst, String type) {
        Instant now = clock.instant(), from = now.minus(Duration.ofHours(6));
        long n = reports.values().stream().filter(r -> inst.equals(r.get("_inst")) && type.equals(r.get("fraud_type"))
                && r.get("created_at") instanceof String t && !Instant.parse(t).isBefore(from)).count();
        Instant last = campaigns.get(inst + "|" + type);
        if (n < 10 || (last != null && last.isAfter(from))) return;
        campaigns.put(inst + "|" + type, now);
        String id = "CMP-" + String.format("%04d", seqCampaign.incrementAndGet());
        String msg = CAMPAIGN_MESSAGES.getOrDefault(type, "Há uma vaga de tentativas de burla. Desconfie de pedidos urgentes de dinheiro ou de códigos.");
        notify(inst, "FRAUD_CAMPAIGN", "HIGH", "Alerta de segurança", msg, "INSTITUTION", null, null);
        outbox.record(inst, "security.campaign.published", Map.of("campaign_id", id, "fraud_type", type, "reports_6h", n), now);
    }

    private void listNotifications(ApiExchange ex, Client c) throws IOException {
        List<Object> l;
        synchronized (notifications) { l = notifications.stream().filter(n -> c.institution().equals(n.get("_inst"))).map(n -> (Object) publicView(n)).toList(); }
        send(ex, 200, Map.of("data", l));
    }

    static String kz(double v) {
        String[] p = String.format(Locale.ROOT, "%.2f", v).split("\\.");
        return p[0].replaceAll("\\B(?=(\\d{3})+(?!\\d))", ".") + "," + p[1] + " Kz";
    }

    // ===================================== Console API (/v1/console) =====================================
    // Utilizadores do Console (sandbox). Em produção: OIDC + MFA (Keycloak, ADR-015). A função vem SEMPRE do token.
    public enum Role { ANALYST, RISK_MANAGER, AUDITOR }
    public record ConsoleUser(String userId, String institution, Role role) { }

    private final Map<String, ConsoleUser> consoleUsers = Map.of(
            "console-analista", new ConsoleUser("USR-ANA-01", "KIANDA_BANK", Role.ANALYST),
            "console-gestor", new ConsoleUser("USR-GES-01", "KIANDA_BANK", Role.RISK_MANAGER),
            "console-gestor-2", new ConsoleUser("USR-GES-02", "KIANDA_BANK", Role.RISK_MANAGER),
            "console-auditor", new ConsoleUser("USR-AUD-01", "KIANDA_BANK", Role.AUDITOR),
            "console-mulemba", new ConsoleUser("USR-MUL-01", "BANCO_MULEMBA", Role.RISK_MANAGER));
    private final Map<String, Map<String, Object>> cases = new ConcurrentHashMap<>();
    private final List<Map<String, Object>> auditLog = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong seqCase = new AtomicLong(), seqAudit = new AtomicLong();

    /** O que cada função pode fazer (menor privilégio, RBAC da Technical Architecture §18). */
    static boolean can(Role r, String action) {
        return switch (action) {
            case "read" -> true;
            case "audit" -> r == Role.RISK_MANAGER || r == Role.AUDITOR;
            case "write" -> r == Role.ANALYST || r == Role.RISK_MANAGER;
            case "confirm_fraud" -> r == Role.RISK_MANAGER;   // segunda aprovação: só o gestor confirma fraude
            case "approve_policy" -> r == Role.RISK_MANAGER;  // e só o gestor põe uma política em produção
            default -> false;
        };
    }

    private void audit(ConsoleUser u, String action, String type, String id, Object summary, String corr) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("_inst", u.institution());
        a.put("audit_id", "AUD-" + String.format("%06d", seqAudit.incrementAndGet()));
        a.put("actor_type", "USER"); a.put("actor_id", u.userId()); a.put("actor_role", u.role().name());
        a.put("action", action); a.put("resource_type", type); a.put("resource_id", id);
        a.put("change_summary", summary); a.put("correlation_id", corr); a.put("created_at", clock.instant().toString());
        auditLog.add(a);   // só se acrescenta; nada no código altera ou apaga entradas
    }

    /**
     * Métricas operacionais. A verdade vem do banco: fraud_classification em /transactions/outcomes
     * (CONFIRMED e SUSPECTED contam como burla, LEGITIMATE como legítima, INCONCLUSIVE fica de fora).
     * Sem rótulos suficientes, o painel diz isso em vez de inventar uma taxa.
     */
    Map<String, Object> metrics(String inst, String mode) {
        List<Map<String, Object>> mine = assessments.values().stream().filter(a -> inst.equals(a.get("_inst"))
                && (mode.equals("ALL") || mode.equals(a.getOrDefault("mode", "LIVE")))).toList();
        Map<String, String> label = new HashMap<>();   // assessment_id -> FRAUD | LEGITIMATE (o último resultado comunicado vence)
        outcomes.values().stream().filter(o -> inst.equals(o.get("_inst")))
                .sorted(Comparator.comparing(o -> String.valueOf(o.get("received_at"))))
                .forEach(o -> {
                    Object fc = o.get("fraud_classification");
                    if ("CONFIRMED".equals(fc) || "SUSPECTED".equals(fc)) label.put((String) o.get("assessment_id"), "FRAUD");
                    else if ("LEGITIMATE".equals(fc)) label.put((String) o.get("assessment_id"), "LEGITIMATE");
                    else if ("INCONCLUSIVE".equals(fc)) label.remove(o.get("assessment_id"));
                });
        long total = mine.size(), flagged = 0, fraud = 0, legit = 0, fraudWarn = 0, fraudReview = 0, legitWarn = 0, legitReview = 0;
        List<Long> lat = new ArrayList<>();
        for (Map<String, Object> a : mine) {
            String rec = (String) a.get("recommendation");
            boolean warn = "WARN".equals(rec) || "REVIEW".equals(rec), review = "REVIEW".equals(rec);
            if (warn) flagged++;
            if (a.get("processing_time_ms") instanceof Number n) lat.add(n.longValue());
            String l = label.get((String) a.get("assessment_id"));
            if ("FRAUD".equals(l)) { fraud++; if (warn) fraudWarn++; if (review) fraudReview++; }
            else if ("LEGITIMATE".equals(l)) { legit++; if (warn) legitWarn++; if (review) legitReview++; }
        }
        Collections.sort(lat);
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("institution", inst);
        o.put("mode", mode);
        o.put("assessments_total", total);
        o.put("labelled", Map.of("fraud", fraud, "legitimate", legit));
        o.put("label_coverage", rate(fraud + legit, total));
        o.put("friction_rate", rate(flagged, total));                       // não precisa de rótulos
        o.put("detection_rate", rate(fraudWarn, fraud));                     // burlas com aviso ou revisão
        o.put("review_recall", rate(fraudReview, fraud));
        o.put("review_precision", rate(fraudReview, fraudReview + legitReview));
        o.put("false_alarm_rate", rate(legitWarn, legit));
        o.put("latency_ms", Map.of("p50", pctl(lat, 0.50), "p95", pctl(lat, 0.95)));
        // Tempo até à denúncia (da operação à denúncia), por canal: é o que decide se a rede protege a vítima seguinte.
        Map<String, Instant> txAt = new HashMap<>();
        for (Map<String, Object> a : mine) if (a.get("_tx_at") != null) txAt.put((String) a.get("transaction_id"), Instant.parse((String) a.get("_tx_at")));
        Map<String, List<Long>> delays = new TreeMap<>();
        for (Map<String, Object> r : reports.values()) {
            if (!inst.equals(r.get("_inst")) || !txAt.containsKey(r.get("transaction_id"))) continue;
            long m = Math.max(0, Duration.between(txAt.get(r.get("transaction_id")), Instant.parse((String) r.get("created_at"))).toMinutes());
            delays.computeIfAbsent("IN_APP".equals(r.get("source")) ? "IN_APP" : "OTHER_CHANNELS", k -> new ArrayList<>()).add(m);
        }
        Map<String, Object> rd = new LinkedHashMap<>();
        delays.forEach((k, v) -> { Collections.sort(v); rd.put(k, Map.of("reports", v.size(), "p50_minutes", pctl(v, 0.5), "p90_minutes", pctl(v, 0.9))); });
        o.put("report_delay", rd);
        o.put("sample_warning", fraud < 30 ? "Menos de 30 burlas classificadas: as taxas ainda não são estáveis." : null);
        o.put("policy_version", engineFor(inst).policy().version());
        o.put("generated_at", clock.instant().toString());
        return o;
    }
    static Double rate(long a, long b) { return b == 0 ? null : Math.round(1000.0 * a / b) / 10.0; }
    static long pctl(List<Long> l, double p) { return l.isEmpty() ? 0 : l.get(Math.min(l.size() - 1, (int) (l.size() * p))); }

    private void handlePolicies(ApiExchange ex, String method, String[] p, Map<String, Object> body, ConsoleUser u,
                                String corr, String reqId) throws IOException {
        String inst = u.institution();
        if (method.equals("GET") && p.length == 2) {
            Policy act = engineFor(inst).policy();
            List<Object> l = policies.values().stream().filter(x -> inst.equals(x.get("_inst")))
                    .sorted(Comparator.comparing(x -> String.valueOf(x.get("created_at")))).map(x -> (Object) publicView(x)).toList();
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("active", policyView(act)); o.put("history", l);
            o.put("guardrails", List.of("DEVICE_COMPROMISED_REVIEW (acesso remoto vai sempre a revisão)",
                    "CONFIRMED_INCIDENT_MIN_WARN (incidente confirmado nunca passa em silêncio)"));
            send(ex, 200, o); return;
        }
        // POST /policies: propor
        if (method.equals("POST") && p.length == 2) {
            String just = body.get("justification") instanceof String j ? j.trim() : "";
            if (just.length() < 20) { error(ex, 422, "JUSTIFICATION_REQUIRED", "Explique a proposta (mínimo 20 caracteres).", "justification", reqId, false); return; }
            Policy base = engineFor(inst).policy();
            Policy prop;
            try { prop = fromChanges(base, body, inst); }
            catch (RuntimeException e) { error(ex, 422, "INVALID_POLICY", "Proposta inválida: " + e.getMessage(), "changes", reqId, false); return; }
            List<String> problems = prop.validate();
            if (!problems.isEmpty()) { error(ex, 422, "POLICY_OUT_OF_BOUNDS", String.join(" ", problems), "changes", reqId, false); return; }
            Map<String, Object> d = prop.diff(base);
            if (d.isEmpty()) { error(ex, 422, "NO_CHANGES", "A proposta é igual à política ativa.", "changes", reqId, false); return; }
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("_inst", inst); x.put("_policy", prop);
            x.put("version", prop.version()); x.put("base_version", base.version()); x.put("status", "PROPOSED");
            x.put("changes", d); x.put("justification", just);
            x.put("impact_preview", impact(inst, base, prop));
            x.put("proposed_by", u.userId()); x.put("created_at", clock.instant().toString());
            policies.put(inst + "|" + prop.version(), x);
            audit(u, "POLICY_PROPOSED", "policy", prop.version(), Map.of("base_version", base.version(), "changes", d), corr);
            send(ex, 201, publicView(x)); return;
        }
        if (method.equals("GET") && p.length == 3) {
            Map<String, Object> x = policies.get(inst + "|" + p[2]);
            if (x == null) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false); return; }
            send(ex, 200, publicView(x)); return;
        }
        // POST /policies/{v}/approve | /reject
        if (method.equals("POST") && p.length == 4 && Set.of("approve", "reject").contains(p[3])) {
            if (!can(u.role(), "approve_policy")) { error(ex, 403, "INSUFFICIENT_PERMISSIONS", "Só o gestor de risco aprova ou rejeita políticas.", null, reqId, false); return; }
            Map<String, Object> x = policies.get(inst + "|" + p[2]);
            if (x == null) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false); return; }
            if (!"PROPOSED".equals(x.get("status"))) { error(ex, 409, "POLICY_NOT_PENDING", "Esta proposta já foi decidida (" + x.get("status") + ").", null, reqId, false); return; }
            if (u.userId().equals(x.get("proposed_by"))) { error(ex, 409, "SELF_APPROVAL_FORBIDDEN", "Quem propõe não pode decidir a própria proposta (quatro olhos).", null, reqId, false); return; }
            String just = body.get("justification") instanceof String j ? j.trim() : "";
            if (just.length() < 20) { error(ex, 422, "JUSTIFICATION_REQUIRED", "Justifique a decisão (mínimo 20 caracteres).", "justification", reqId, false); return; }
            synchronized (this) {
                Policy act = engineFor(inst).policy();
                if (p[3].equals("approve")) {
                    if (!act.version().equals(x.get("base_version"))) { error(ex, 409, "POLICY_BASE_OUTDATED", "A política ativa mudou desde a proposta. Proponha de novo sobre a versão " + act.version() + ".", null, reqId, false); return; }
                    engines.put(inst, new RiskEngine((Policy) x.get("_policy")));
                    policies.values().stream().filter(y -> inst.equals(y.get("_inst")) && "ACTIVE".equals(y.get("status"))).forEach(y -> y.put("status", "RETIRED"));
                    x.put("status", "ACTIVE"); x.put("activated_at", clock.instant().toString());
                } else x.put("status", "REJECTED");
                x.put("decided_by", u.userId()); x.put("decision_justification", just); x.put("decided_at", clock.instant().toString());
            }
            audit(u, p[3].equals("approve") ? "POLICY_APPROVED" : "POLICY_REJECTED", "policy", p[2],
                    Map.of("status", x.get("status"), "base_version", x.get("base_version")), corr);
            send(ex, 200, publicView(x)); return;
        }
        error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false);
    }

    /** Aplica as alterações pedidas à política ativa e dá-lhe a versão seguinte (1.0-sandbox -> 1.1-sandbox). */
    @SuppressWarnings("unchecked")
    private Policy fromChanges(Policy base, Map<String, Object> body, String inst) {
        Map<String, Object> ch = body.get("changes") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        int warn = ch.get("warn_min") instanceof Number n ? n.intValue() : base.warnMin();
        int review = ch.get("review_min") instanceof Number n ? n.intValue() : base.reviewMin();
        Boolean strict = ch.get("strict_device") instanceof Boolean b ? b : base.strictDevice();
        Boolean merch = ch.get("merchant_exempt") instanceof Boolean b ? b : base.merchantExempt();
        Map<String, Integer> w = new HashMap<>(base.weights());
        if (ch.get("weights") instanceof Map<?, ?> wm)
            for (var e : wm.entrySet()) {
                if (!(e.getValue() instanceof Number n)) throw new IllegalArgumentException("peso não numérico em " + e.getKey());
                w.put(String.valueOf(e.getKey()), n.intValue());
            }
        for (String k : ch.keySet())
            if (!Set.of("warn_min", "review_min", "strict_device", "merchant_exempt", "weights").contains(k))
                throw new IllegalArgumentException("campo desconhecido " + k);
        String[] v = base.version().split("-", 2)[0].split("\\.");
        int major = Integer.parseInt(v[0]);
        long minor = Integer.parseInt(v[1]) + 1;
        while (policies.containsKey(inst + "|" + major + "." + minor + "-sandbox")) minor++;
        return new Policy(major + "." + minor + "-sandbox", warn, review, strict, merch, w);
    }

    /** Pré-visualização: reavalia as operações já vistas com a política proposta, sem afetar nada. */
    private Map<String, Object> impact(String inst, Policy base, Policy prop) {
        RiskEngine now = new RiskEngine(base), next = new RiskEngine(prop);
        Map<String, Long> before = new TreeMap<>(), after = new TreeMap<>(), moves = new TreeMap<>();
        int n = 0;
        for (Map<String, Object> a : assessments.values()) {
            if (!inst.equals(a.get("_inst")) || !(a.get("_signals") instanceof Signals sg)) continue;
            String b = now.evaluate(sg).recommendation().name(), c = next.evaluate(sg).recommendation().name();
            before.merge(b, 1L, Long::sum); after.merge(c, 1L, Long::sum);
            if (!b.equals(c)) moves.merge(b + "->" + c, 1L, Long::sum);
            n++;
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("assessments_replayed", n); o.put("before", before); o.put("after", after); o.put("changes", moves);
        o.put("note", "Reavaliação das operações já recebidas. Não altera avaliações passadas: a política só vale para avaliações novas.");
        return o;
    }

    static Map<String, Object> policyView(Policy p) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("version", p.version()); o.put("warn_min", p.warnMin()); o.put("review_min", p.reviewMin());
        o.put("strict_device", p.strictDeviceRule()); o.put("merchant_exempt", p.merchantAmountExempt());
        Map<String, Integer> w = new TreeMap<>();
        for (String k : Policy.BASE_WEIGHTS.keySet()) w.put(k, p.weight(k));
        o.put("weights", w);
        return o;
    }

    private void handleConsole(ApiExchange ex, String method, String[] p, String reqId) throws IOException {
        String h = ex.header("Authorization");
        ConsoleUser u = h != null && h.startsWith("Bearer ") ? consoleUsers.get(h.substring(7).trim()) : null;
        if (u == null) { error(ex, 401, "INVALID_TOKEN", "Sessão inválida ou expirada.", null, reqId, false); return; }
        String corr = Optional.ofNullable(ex.header("X-Correlation-ID")).orElse(reqId);
        String inst = u.institution();
        Map<String, Object> body = Map.of();
        if (method.equals("POST") || method.equals("PATCH")) {
            if (!can(u.role(), "write")) { error(ex, 403, "INSUFFICIENT_PERMISSIONS", "A função " + u.role() + " só consulta.", null, reqId, false); return; }
            try {
                @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) Json.parse(new String(ex.body(), StandardCharsets.UTF_8));
                body = m;
            } catch (RuntimeException e) { error(ex, 400, "INVALID_REQUEST", "Pedido JSON inválido.", null, reqId, false); return; }
        }
        String r = String.join("/", Arrays.copyOfRange(p, 1, p.length));   // sem "console"
        // ---- GET /overview ----
        if (method.equals("GET") && r.equals("overview")) {
            // a visão geral é a operação real: avaliações em sombra contam à parte
            List<Map<String, Object>> mine = assessments.values().stream().filter(a -> inst.equals(a.get("_inst"))
                    && !"SHADOW".equals(a.get("mode"))).toList();
            Map<String, Long> rec = new TreeMap<>();
            Map<String, Long> fac = new TreeMap<>();
            for (Map<String, Object> a : mine) {
                rec.merge((String) a.get("recommendation"), 1L, Long::sum);
                if (!"ALLOW".equals(a.get("recommendation")))
                    for (Object f : (List<?>) a.get("risk_factors")) fac.merge((String) f, 1L, Long::sum);
            }
            long allow = rec.getOrDefault("ALLOW", 0L);
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("assessments_total", mine.size());
            o.put("by_recommendation", rec);
            o.put("no_additional_intervention_rate", mine.isEmpty() ? null : Math.round(1000.0 * allow / mine.size()) / 10.0);
            o.put("alerts_open", alerts.stream().filter(a -> inst.equals(a.get("_inst")) && "OPEN".equals(a.get("status"))).count());
            o.put("cases_open", cases.values().stream().filter(c -> inst.equals(c.get("_inst")) && !"CLOSED".equals(c.get("status"))).count());
            o.put("top_risk_factors", fac.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(8)
                    .map(e -> Map.of("code", e.getKey(), "count", e.getValue())).toList());
            o.put("shadow_assessments_total", assessments.values().stream().filter(a -> inst.equals(a.get("_inst")) && "SHADOW".equals(a.get("mode"))).count());
            o.put("institution", inst);
            send(ex, 200, o); return;
        }
        // ---- GET /metrics?mode=LIVE|SHADOW|ALL: o painel de impacto, calculado a partir dos resultados que o banco comunicou ----
        if (method.equals("GET") && r.equals("metrics")) {
            String q = Optional.ofNullable(ex.rawQuery()).orElse("");
            String mode = Arrays.stream(q.split("&")).filter(x -> x.startsWith("mode=")).map(x -> x.substring(5).toUpperCase()).findFirst().orElse("ALL");
            if (!Set.of("LIVE", "SHADOW", "ALL").contains(mode)) { error(ex, 422, "INVALID_MODE", "mode: LIVE, SHADOW ou ALL.", "mode", reqId, false); return; }
            send(ex, 200, metrics(inst, mode)); return;
        }
        // ---- Políticas de risco: propor -> pré-visualizar impacto -> aprovar (quatro olhos) -> só afeta avaliações novas ----
        if (p.length >= 2 && p[1].equals("policies")) { handlePolicies(ex, method, p, body, u, corr, reqId); return; }
        // ---- GET /alerts, PATCH /alerts/{id} ----
        if (method.equals("GET") && r.equals("alerts")) {
            List<Object> l;
            synchronized (alerts) { l = alerts.stream().filter(a -> inst.equals(a.get("_inst"))).map(a -> (Object) publicView(a)).toList(); }
            send(ex, 200, Map.of("data", l)); return;
        }
        if (method.equals("PATCH") && p.length == 3 && p[1].equals("alerts")) {
            Map<String, Object> al = alerts.stream().filter(a -> inst.equals(a.get("_inst")) && p[2].equals(a.get("alert_id"))).findFirst().orElse(null);
            if (al == null) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false); return; }
            Object st = body.get("status");
            if (!Set.of("OPEN", "IN_REVIEW", "CLOSED").contains(st)) { error(ex, 422, "INVALID_STATUS", "status: OPEN, IN_REVIEW ou CLOSED.", "status", reqId, false); return; }
            String before = (String) al.get("status");
            al.put("status", st);
            audit(u, "ALERT_STATUS_CHANGED", "alert", (String) al.get("alert_id"), Map.of("from", before, "to", st), corr);
            send(ex, 200, publicView(al)); return;
        }
        // ---- GET /recipients/{id}, /recipients/{id}/network ----
        if (method.equals("GET") && p.length >= 3 && p[1].equals("recipients")) {
            String acc = p[2];
            if (p.length == 4 && p[3].equals("network")) {
                List<Tx> in, out;
                synchronized (attempts) { in = attempts.stream().filter(t -> acc.equals(t.recipient())).toList(); }
                out = history.getOrDefault(inst + "|" + acc, List.of());
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("recipient_id", acc);
                o.put("inbound", in.stream().map(Tx::sender).distinct().limit(50).map(s -> {
                    Map<String, Object> n = new LinkedHashMap<>();
                    n.put("account_id", s);
                    n.put("reported", reportedBy(inst, s, acc));
                    return n; }).toList());
                o.put("outbound", out.stream().map(Tx::recipient).distinct().limit(50).toList());
                o.put("depth", 1);
                o.put("note", "Uma ligação financeira não prova fraude.");
                audit(u, "RECIPIENT_NETWORK_VIEWED", "recipient", acc, Map.of(), corr);
                send(ex, 200, o); return;
            }
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("recipient_id", acc);
            o.put("profile_status", recipientStatus.getOrDefault(inst + "|" + acc, RecipientStatus.NO_KNOWN_INDICATORS).name());
            o.put("reports", reports.values().stream().filter(rp -> inst.equals(rp.get("_inst")) && acc.equals(rp.get("reported_account_id")))
                    .map(rp -> Map.of("report_id", rp.get("report_id"), "fraud_type", rp.get("fraud_type"), "verification_status", rp.get("verification_status"))).toList());
            o.put("assessments", assessments.values().stream().filter(a -> inst.equals(a.get("_inst")) && acc.equals(a.get("_recipient")))
                    .map(a -> Map.of("assessment_id", a.get("assessment_id"), "transaction_id", a.get("transaction_id"),
                            "recommendation", a.get("recommendation"), "risk_score", String.valueOf(a.get("risk_score")))).toList());
            o.put("cases", cases.values().stream().filter(c -> inst.equals(c.get("_inst")) && acc.equals(c.get("recipient_id"))).map(c -> c.get("case_id")).toList());
            audit(u, "RECIPIENT_VIEWED", "recipient", acc, Map.of(), corr);
            send(ex, 200, o); return;
        }
        // ---- cases ----
        if (method.equals("GET") && r.equals("cases")) {
            send(ex, 200, Map.of("data", cases.values().stream().filter(c -> inst.equals(c.get("_inst"))).map(c -> (Object) publicView(c)).toList())); return;
        }
        if (method.equals("POST") && r.equals("cases")) {
            if (!(body.get("recipient_id") instanceof String acc)) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: recipient_id.", "recipient_id", reqId, false); return; }
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("_inst", inst);
            c.put("case_id", "CASE-" + String.format("%04d", seqCase.incrementAndGet()));
            c.put("recipient_id", acc);
            c.put("title", body.getOrDefault("title", "Investigação de " + acc));
            c.put("priority", body.getOrDefault("priority", "HIGH"));
            c.put("status", "OPEN");
            c.put("assigned_user_id", u.userId());
            c.put("alert_ids", body.getOrDefault("alert_ids", List.of()));
            c.put("notes", new ArrayList<>());
            c.put("created_at", clock.instant().toString());
            cases.put((String) c.get("case_id"), c);
            if (body.get("alert_ids") instanceof List<?> ids)
                alerts.stream().filter(a -> inst.equals(a.get("_inst")) && ids.contains(a.get("alert_id"))).forEach(a -> a.put("status", "IN_REVIEW"));
            audit(u, "CASE_OPENED", "case", (String) c.get("case_id"), Map.of("recipient_id", acc), corr);
            send(ex, 201, publicView(c)); return;
        }
        if (p.length >= 3 && p[1].equals("cases")) {
            Map<String, Object> c = cases.get(p[2]);
            if (c == null || !inst.equals(c.get("_inst"))) { error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false); return; }
            if ("CLOSED".equals(c.get("status")) && !method.equals("GET")) { error(ex, 409, "CASE_CLOSED", "O caso está encerrado.", null, reqId, false); return; }
            if (method.equals("PATCH") && p.length == 3) {
                if (body.get("status") instanceof String st) {
                    if (!Set.of("OPEN", "IN_INVESTIGATION").contains(st)) { error(ex, 422, "INVALID_STATUS", "Para encerrar use /outcomes.", "status", reqId, false); return; }
                    c.put("status", st);
                }
                if (body.get("assigned_user_id") instanceof String a) c.put("assigned_user_id", a);
                audit(u, "CASE_UPDATED", "case", p[2], body, corr);
                send(ex, 200, publicView(c)); return;
            }
            if (method.equals("POST") && p.length == 4 && p[3].equals("notes")) {
                if (!(body.get("text") instanceof String t) || t.isBlank()) { error(ex, 422, "MISSING_FIELD", "Campo obrigatório: text.", "text", reqId, false); return; }
                @SuppressWarnings("unchecked") List<Object> notes = (List<Object>) c.get("notes");
                notes.add(Map.of("author", u.userId(), "text", t, "created_at", clock.instant().toString()));
                audit(u, "CASE_NOTE_ADDED", "case", p[2], Map.of("length", t.length()), corr);
                send(ex, 201, publicView(c)); return;
            }
            if (method.equals("POST") && p.length == 4 && p[3].equals("outcomes")) {
                Object concl = body.get("conclusion");
                if (!Set.of("CONFIRMED_FRAUD", "INCONCLUSIVE", "DISMISSED").contains(concl)) { error(ex, 422, "INVALID_CONCLUSION", "conclusion: CONFIRMED_FRAUD, INCONCLUSIVE ou DISMISSED.", "conclusion", reqId, false); return; }
                if (!(body.get("justification") instanceof String j) || j.trim().length() < 20) {   // DB-009: conclusão fundamentada
                    error(ex, 422, "JUSTIFICATION_REQUIRED", "A conclusão exige uma fundamentação (20 caracteres ou mais).", "justification", reqId, false); return;
                }
                if (concl.equals("CONFIRMED_FRAUD") && !can(u.role(), "confirm_fraud")) {
                    error(ex, 403, "INSUFFICIENT_PERMISSIONS", "Confirmar fraude exige a aprovação de um gestor de risco.", null, reqId, false); return;
                }
                c.put("status", "CLOSED");
                c.put("conclusion", concl);
                c.put("justification", body.get("justification"));
                c.put("closed_by", u.userId());
                c.put("resolved_at", clock.instant().toString());
                // Feedback loop (Risk Engine Spec §14): muda o ESTADO do destinatário, nunca as regras do motor.
                String key = inst + "|" + c.get("recipient_id");
                if (concl.equals("CONFIRMED_FRAUD")) recipientStatus.put(key, RecipientStatus.CONFIRMED_INCIDENT);
                if (concl.equals("DISMISSED")) recipientStatus.put(key, RecipientStatus.DISMISSED);
                // Denúncias à espera do analista seguem a conclusão do caso
                if (!concl.equals("INCONCLUSIVE"))
                    reports.values().stream().filter(x -> inst.equals(x.get("_inst")) && c.get("recipient_id").equals(x.get("reported_account_id"))
                            && "PENDING_ANALYST_REVIEW".equals(x.get("verification_status")))
                            .forEach(x -> x.put("verification_status", concl.equals("CONFIRMED_FRAUD") ? "CORROBORATED" : "DISMISSED"));
                alerts.stream().filter(a -> inst.equals(a.get("_inst")) && c.get("recipient_id").equals(a.get("recipient_id"))
                        && "REPORTS_ON_ESTABLISHED_ACCOUNT".equals(a.get("alert_type"))).forEach(a -> a.put("status", "CLOSED"));
                alerts.stream().filter(a -> inst.equals(a.get("_inst")) && ((List<?>) c.get("alert_ids")).contains(a.get("alert_id"))).forEach(a -> a.put("status", "CLOSED"));
                audit(u, "CASE_CONCLUDED", "case", p[2], Map.of("conclusion", concl), corr);
                outbox.record(inst, "fraud.case.resolved", Map.of("case_id", p[2], "conclusion", concl), clock.instant());
                if (!concl.equals("INCONCLUSIVE"))
                    outbox.record(inst, "recipient.risk.updated", Map.of("recipient_id", c.get("recipient_id"),
                            "profile_status", recipientStatus.get(key).name()), clock.instant());
                send(ex, 200, publicView(c)); return;
            }
            if (method.equals("GET") && p.length == 3) { send(ex, 200, publicView(c)); return; }
        }
        // ---- GET /audit-logs ----
        if (method.equals("GET") && r.equals("audit-logs")) {
            if (!can(u.role(), "audit")) { error(ex, 403, "INSUFFICIENT_PERMISSIONS", "Só gestores de risco e auditores consultam a auditoria.", null, reqId, false); return; }
            List<Object> l;
            synchronized (auditLog) { l = auditLog.stream().filter(a -> inst.equals(a.get("_inst"))).map(a -> (Object) publicView(a)).toList(); }
            send(ex, 200, Map.of("data", l)); return;
        }
        error(ex, 404, "RESOURCE_NOT_FOUND", "Recurso indisponível.", null, reqId, false);
    }

    /** Houve uma denúncia sobre uma operação deste remetente para esta conta? */
    private boolean reportedBy(String inst, String sender, String recipient) {
        Set<String> txs = new HashSet<>();
        for (Map<String, Object> a : assessments.values())
            if (inst.equals(a.get("_inst")) && sender.equals(a.get("_sender")) && recipient.equals(a.get("_recipient"))) txs.add((String) a.get("transaction_id"));
        return reports.values().stream().anyMatch(r -> inst.equals(r.get("_inst")) && recipient.equals(r.get("reported_account_id")) && txs.contains(r.get("transaction_id")));
    }

    // ===================================== utilitários =====================================
    static Map<String, Object> publicView(Map<String, Object> m) {
        Map<String, Object> o = new LinkedHashMap<>(m);
        o.keySet().removeIf(k -> k.startsWith("_"));
        return o;
    }

    /** Conteúdo canónico do pedido (para idempotência e imutabilidade das revisões). */
    static String canonical(Map<String, Object> b) { return Json.stringify(new TreeMap<>(b)); }

    static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            String[] p = kv.split("=", 2);
            if (p.length == 2) m.put(URLDecoder.decode(p[0], StandardCharsets.UTF_8), URLDecoder.decode(p[1], StandardCharsets.UTF_8));
        }
        return m;
    }

    private void error(ApiExchange ex, int status, String code, String msg, String field, String reqId, boolean retryable) throws IOException {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("code", code); e.put("message", msg); e.put("field", field); e.put("request_id", reqId); e.put("retryable", retryable);
        send(ex, status, Map.of("error", e));
    }

    private static void send(ApiExchange ex, int status, Object body) throws IOException {
        byte[] out = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
        ex.setHeader("Content-Type", "application/json; charset=utf-8");
        ex.respond(status, out);
    }
}
