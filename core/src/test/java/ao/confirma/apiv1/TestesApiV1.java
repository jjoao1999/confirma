package ao.confirma.apiv1;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;

/** Estratégia de testes da API Specification v1.0 (API-T01 a API-T18), com pedidos HTTP reais. */
public final class TestesApiV1 {
    static int total = 0, falhas = 0;
    static final HttpClient http = HttpClient.newHttpClient();
    static String base;
    static ConfirmaApiV1 api;
    static int seq = 100;

    public static void main(String[] a) throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T08:30:00Z"), ZoneOffset.ofHours(1));
        api = new ConfirmaApiV1(0, ConfirmaApiV1.sandboxClients(), clock);
        api.start();
        base = "http://127.0.0.1:" + api.port() + "/v1";
        try { correr(); } finally { api.stop(); }
        System.out.printf("%nAPI v1.0: %d/%d testes passaram%n", total - falhas, total);
        if (falhas > 0) System.exit(1);
    }

    static String tx(String id, int rev, String sender, String recipient, double amount, String type, String init, String extra) {
        return """
            {"transaction_id":"%s","transaction_revision":%d,"sender_id":"%s","recipient_id":"%s","amount":%s,
             "currency":"AOA","channel":"MOBILE_BANKING","transaction_type":"%s","initiation_type":"%s",
             "timestamp":"2026-12-01T09:30:00+01:00"%s}""".formatted(id, rev, sender, recipient, amount, type, init,
                extra == null ? "" : "," + extra);
    }

    static final String SDK_OK = "\"context\":{\"device_reference\":\"DEV-001\",\"device_signals\":{\"in_call\":false,\"remote_access\":false,\"screen_overlay\":false,\"sideloaded_app\":false}}";

    static void correr() throws Exception {
        var r = get("/health", null);
        verifica("health 200 sem token", r.statusCode() == 200 && r.body().contains("\"AVAILABLE\""));

        // API-T01 baixo risco: pagamento habitual a destinatário conhecido
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-T01", 1, "ACC-001", "ACC-002", 24_000, "TRANSFER", "CUSTOMER_INITIATED", SDK_OK), null);
        verifica("API-T01 baixo risco -> 200 + ALLOW", r.statusCode() == 200 && r.body().contains("\"recommendation\":\"ALLOW\""));
        verifica("API-T01 direção explícita (OUTGOING)", r.body().contains("\"operation_direction\":\"OUTGOING\""));

        // API-T02 moderado: em chamada + novo destinatário + montante alto
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-T02", 1, "ACC-001", "ACC-900", 100_000, "TRANSFER", "CUSTOMER_INITIATED",
                "\"context\":{\"device_reference\":\"DEV-001\",\"device_signals\":{\"in_call\":true,\"remote_access\":false,\"screen_overlay\":false,\"sideloaded_app\":false}}"), null);
        verifica("API-T02 moderado -> 200 + WARN", r.statusCode() == 200 && r.body().contains("\"recommendation\":\"WARN\""));
        verifica("API-T02 mensagem do alerta em chamada", r.body().contains("Está ao telefone?"));

        // API-T03 elevado: exemplo TX-000841 da especificação (65 pontos)
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-000841", 1, "ACC-001", "ACC-2048", 250_000, "TRANSFER", "CUSTOMER_INITIATED",
                "\"context\":{\"device_reference\":\"DEV-001\",\"session_reference\":\"SES-0841\",\"balance_ratio\":0.9,\"device_signals\":{\"in_call\":false,\"remote_access\":false,\"screen_overlay\":false,\"sideloaded_app\":false}}"), null);
        verifica("API-T03 elevado -> 200 + REVIEW", r.statusCode() == 200 && r.body().contains("\"recommendation\":\"REVIEW\""));
        verifica("API-T03 pontuação 65 = 15/10/40 (como na especificação)", r.body().contains("\"risk_score\":65")
                && r.body().contains("\"sender\":15") && r.body().contains("\"transaction\":10") && r.body().contains("\"recipient\":40"));
        verifica("API-T03 códigos da especificação", r.body().contains("UNUSUAL_SENDER_BEHAVIOR") && r.body().contains("UNUSUAL_TRANSACTION_PATTERN")
                && r.body().contains("CORROBORATED_FRAUD_REPORTS") && r.body().contains("RELEVANT_CONFIRMED_INCIDENT"));
        String idElevado = campo(r.body(), "assessment_id");

        // P0 falsa atualização: acesso remoto -> REVIEW
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-FA1", 1, "ACC-001", "ACC-777", 30_000, "TRANSFER", "CUSTOMER_INITIATED",
                "\"context\":{\"device_reference\":\"DEV-001\",\"device_signals\":{\"remote_access\":true}}"), null);
        verifica("P0 falsa atualização -> REVIEW com regra DEVICE_COMPROMISED_REVIEW", r.body().contains("\"recommendation\":\"REVIEW\"")
                && r.body().contains("DEVICE_COMPROMISED_REVIEW") && r.body().contains("nunca pedem atualizações"));

        // Smart Authorization: pedido de pagamento iniciado por terceiro
        r = post("/risk/evaluate", "sandbox-kianda", """
            {"transaction_id":"TX-000842","transaction_revision":1,"sender_id":"ACC-001","recipient_id":"ACC-2048","amount":35700,
             "currency":"AOA","channel":"MCX_EXPRESS","transaction_type":"PAYMENT_REQUEST","initiation_type":"THIRD_PARTY_REQUEST",
             "timestamp":"2026-12-01T10:15:00+01:00"}""", null);
        verifica("Smart Authorization: PAYMENT_NOT_RECEIPT + PAY", r.body().contains("\"warning_code\":\"PAYMENT_NOT_RECEIPT\"")
                && r.body().contains("\"confirmation_action\":\"PAY\"") && r.body().contains("\"recommendation\":\"WARN\""));

        // API-T04 / T05
        verifica("API-T04 token inválido -> 401", post("/risk/evaluate", "nao-existe", tx("X", 1, "A", "B", 1, "TRANSFER", "CUSTOMER_INITIATED", null), null).statusCode() == 401);
        verifica("API-T04 token expirado -> 401 INVALID_TOKEN", post("/risk/evaluate", "sandbox-kianda-expired", tx("X", 1, "A", "B", 1, "TRANSFER", "CUSTOMER_INITIATED", null), null).body().contains("INVALID_TOKEN"));
        r = post("/risk/evaluate", "sandbox-kianda-readonly", tx("X", 1, "A", "B", 1, "TRANSFER", "CUSTOMER_INITIATED", null), null);
        verifica("API-T05 permissão insuficiente -> 403", r.statusCode() == 403 && r.body().contains("INSUFFICIENT_PERMISSIONS"));
        verifica("API-T05 token só de leitura consulta avaliação -> 200", get("/assessments/" + idElevado, "sandbox-kianda-readonly").statusCode() == 200);

        // API-T06
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-T06", 1, "ACC-001", "ACC-002", -500, "TRANSFER", "CUSTOMER_INITIATED", null), null);
        verifica("API-T06 montante negativo -> 422 INVALID_TRANSACTION_AMOUNT", r.statusCode() == 422 && r.body().contains("INVALID_TRANSACTION_AMOUNT")
                && r.body().contains("\"retryable\":false"));
        verifica("Moeda não suportada -> 422", post("/risk/evaluate", "sandbox-kianda",
                tx("TX-USD", 1, "ACC-001", "ACC-002", 10, "TRANSFER", "CUSTOMER_INITIATED", null).replace("AOA", "USD"), null).body().contains("INVALID_CURRENCY"));
        verifica("JSON inválido -> 400", post("/risk/evaluate", "sandbox-kianda", "{nao é json", null).statusCode() == 400);

        // API-T07 / T08
        String corpo = tx("TX-T07", 1, "ACC-001", "ACC-003", 20_000, "TRANSFER", "CUSTOMER_INITIATED", SDK_OK);
        var r1 = post("/risk/evaluate", "sandbox-kianda", corpo, "REQ-0841");
        var r2 = post("/risk/evaluate", "sandbox-kianda", corpo, "REQ-0841");
        verifica("API-T07 duplicado -> mesmo assessment_id", r1.statusCode() == 200 && campo(r1.body(), "assessment_id").equals(campo(r2.body(), "assessment_id")));
        var r3 = post("/risk/evaluate", "sandbox-kianda", corpo.replace("20000.0", "21000.0"), "REQ-0841");
        verifica("API-T08 mesma chave, dados diferentes -> 409", r3.statusCode() == 409 && r3.body().contains("IDEMPOTENCY_CONFLICT"));

        // API-T09
        api.setEngineAvailable(false);
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-T09", 1, "ACC-001", "ACC-002", 10_000, "TRANSFER", "CUSTOMER_INITIATED", null), null);
        verifica("API-T09 motor indisponível -> 503, nunca ALLOW", r.statusCode() == 503 && r.body().contains("ENGINE_UNAVAILABLE") && !r.body().contains("ALLOW"));
        verifica("health 503 com motor indisponível", get("/health", null).statusCode() == 503);
        api.setEngineAvailable(true);

        // API-T10
        int ultimo = 0;
        for (int i = 0; i < 4; i++) ultimo = get("/alerts", "sandbox-kianda-limited").statusCode();
        verifica("API-T10 limite excedido -> 429", ultimo == 429);

        // API-T11
        r = get("/assessments/" + idElevado, "sandbox-mulemba");
        verifica("API-T11 outra instituição não vê a avaliação -> 404", r.statusCode() == 404);
        verifica("API-T11 outra instituição não vê os alertas", !get("/alerts", "sandbox-mulemba").body().contains(idElevado));

        // API-T12
        r = post("/risk/evaluate", "sandbox-kianda", tx("TX-T12", 1, "ACC-001", "+244 9XX XXX XXX", 40_000, "TRANSFER", "CUSTOMER_INITIATED",
                "\"context\":{\"recipient_resolved\":false}"), null);
        verifica("API-T12 contexto essencial indisponível -> UNDETERMINED", r.body().contains("\"recommendation\":\"UNDETERMINED\"")
                && r.body().contains("\"risk_score\":null"));

        // API-T13 webhooks: fora desta fatia (fica para a fase 7 do roadmap)

        // API-T14
        String base1 = tx("TX-T14", 1, "ACC-001", "ACC-002", 20_000, "TRANSFER", "CUSTOMER_INITIATED", SDK_OK);
        String id1 = campo(post("/risk/evaluate", "sandbox-kianda", base1, null).body(), "assessment_id");
        r = post("/risk/evaluate", "sandbox-kianda", base1.replace("ACC-002", "ACC-555"), null);
        verifica("API-T14 destinatário alterado na mesma revisão -> 409 REVISION_CONFLICT", r.statusCode() == 409 && r.body().contains("REVISION_CONFLICT"));
        r = post("/risk/evaluate", "sandbox-kianda", base1.replace("ACC-002", "ACC-555").replace("\"transaction_revision\":1", "\"transaction_revision\":2"), null);
        verifica("API-T14 nova revisão -> nova avaliação (novo ID)", r.statusCode() == 200 && !campo(r.body(), "assessment_id").equals(id1));

        // API-T15
        r = post("/payments/verify", "sandbox-kianda", "{\"payment_reference\":\"PAY-008421\",\"expected_amount\":85000,\"currency\":\"AOA\",\"recipient_id\":\"ACC-002\"}", null);
        verifica("Pagamento confirmado pelo banco -> CREDITED", r.body().contains("\"payment_status\":\"CREDITED\"") && r.body().contains("\"amount_match\":true"));
        verifica("Pagamento pendente -> PENDING", post("/payments/verify", "sandbox-kianda", "{\"payment_reference\":\"PAY-008422\"}", null).body().contains("\"PENDING\""));
        verifica("Pagamento inexistente -> NOT_FOUND", post("/payments/verify", "sandbox-kianda", "{\"payment_reference\":\"FOTO-FALSA\"}", null).body().contains("\"NOT_FOUND\""));
        api.setBankSourceAvailable(false);
        r = post("/payments/verify", "sandbox-kianda", "{\"payment_reference\":\"PAY-008421\"}", null);
        verifica("API-T15 sem confirmação bancária -> nunca CREDITED", r.body().contains("\"UNVERIFIED\"") && !r.body().contains("CREDITED"));
        api.setBankSourceAvailable(true);

        // API-T16
        r = post("/fraud/reports", "sandbox-kianda", "{\"external_report_id\":\"REP-KB-001\",\"transaction_id\":\"TX-X1\",\"reported_account_id\":\"ACC-NOVA\",\"fraud_type\":\"FAKE_APP_UPDATE\",\"source\":\"MOBILE_BANKING\"}", null);
        verifica("API-T16 denúncia -> 201 RECEIVED / UNVERIFIED", r.statusCode() == 201 && r.body().contains("\"UNVERIFIED\""));
        String rep = campo(r.body(), "report_id");
        verifica("Denúncia consultável", get("/fraud/reports/" + rep, "sandbox-kianda").statusCode() == 200);
        verifica("Denúncia invisível para outra instituição", get("/fraud/reports/" + rep, "sandbox-mulemba").statusCode() == 404);
        verifica("API-T16 uma denúncia não marca o destinatário", get("/recipients/ACC-NOVA/risk", "sandbox-kianda").body().contains("\"NO_KNOWN_INDICATORS\""));
        post("/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-X2\",\"reported_account_id\":\"ACC-NOVA\",\"fraud_type\":\"FAKE_APP_UPDATE\"}", null);
        r = get("/recipients/ACC-NOVA/risk", "sandbox-kianda");
        verifica("Duas denúncias corroboradas -> FLAGGED (não fraude confirmada)", r.body().contains("\"FLAGGED\"") && r.body().contains("CORROBORATED_REPORTS")
                && r.body().contains("\"INSTITUTION_ONLY\""));

        // API-T17
        String corpo17 = tx("TX-T17", 1, "ACC-001", "ACC-002", 20_000, "TRANSFER", "CUSTOMER_INITIATED", SDK_OK);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<String>> fs = new ArrayList<>();
        for (int i = 0; i < 8; i++) fs.add(pool.submit(() -> campo(post("/risk/evaluate", "sandbox-kianda", corpo17, "REQ-T17").body(), "assessment_id")));
        Set<String> ids = new HashSet<>();
        for (var f : fs) ids.add(f.get());
        pool.shutdown();
        verifica("API-T17 8 duplicados simultâneos -> uma avaliação lógica", ids.size() == 1);

        // Outcomes + API-T18
        String out = "{\"transaction_id\":\"TX-000841\",\"transaction_revision\":1,\"assessment_id\":\"" + idElevado + "\",\"bank_decision\":\"DECLINE\",\"transaction_status\":\"DECLINED\",\"intervention_applied\":\"ADDITIONAL_REVIEW\",\"reason_code\":\"BANK_RISK_POLICY\",\"fraud_classification\":\"SUSPECTED\",\"event_id\":\"EVT-000841\",\"timestamp\":\"2026-12-01T09:32:00+01:00\"}";
        verifica("Outcome registado -> 201", post("/transactions/outcomes", "sandbox-kianda", out, null).statusCode() == 201);
        r = post("/transactions/outcomes", "sandbox-kianda", out, null);
        verifica("API-T18 evento repetido -> sem duplicação", r.statusCode() == 200 && r.body().contains("DUPLICATE_IGNORED"));
        verifica("Outcome de outra instituição -> 404", post("/transactions/outcomes", "sandbox-mulemba", out.replace("EVT-000841", "EVT-M1"), null).statusCode() == 404);

        // Alertas
        r = get("/alerts?status=OPEN&priority=HIGH&limit=1", "sandbox-kianda");
        verifica("Alertas filtrados e paginados", r.statusCode() == 200 && r.body().contains("\"priority\":\"HIGH\"") && r.body().contains("\"has_more\":true"));

        // Consulta histórica sem recalcular
        r = get("/assessments/" + idElevado, "sandbox-kianda");
        verifica("Assessment histórico preservado (65, REVIEW)", r.body().contains("\"risk_score\":65") && r.body().contains("\"REVIEW\""));
        verifica("Sem campos internos na resposta", !r.body().contains("_inst"));
        verifica("Recurso inexistente -> 404", get("/nao-existe", "sandbox-kianda").statusCode() == 404);
    }

    // ---------- utilitários ----------
    static HttpResponse<String> post(String path, String token, String body, String idem) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                .header("X-Correlation-ID", "COR-" + (seq++)).POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (idem != null) b.header("Idempotency-Key", idem);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> get(String path, String token) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + path)).GET();
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static String campo(String json, String nome) {
        int i = json.indexOf("\"" + nome + "\":\"");
        if (i < 0) return "";
        int s = i + nome.length() + 4;
        return json.substring(s, json.indexOf('"', s));
    }

    static void verifica(String nome, boolean ok) {
        total++;
        if (ok) System.out.println("  OK    " + nome);
        else { falhas++; System.out.println("  FALHA " + nome); }
    }
}
