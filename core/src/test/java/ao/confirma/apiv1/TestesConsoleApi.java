package ao.confirma.apiv1;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

/** Testes da API do Console (/v1/console): RBAC, casos com conclusão fundamentada, auditoria e o ciclo de feedback. */
public final class TestesConsoleApi {
    static int total = 0, falhas = 0;
    static final HttpClient http = HttpClient.newHttpClient();
    static String base;

    public static void main(String[] a) throws Exception {
        ConfirmaApiV1 api = new ConfirmaApiV1(0, ConfirmaApiV1.sandboxClients(),
                Clock.fixed(Instant.parse("2026-12-01T09:00:00Z"), ZoneOffset.ofHours(1)));
        api.start();
        base = "http://127.0.0.1:" + api.port() + "/v1";
        try { correr(); } finally { api.stop(); }
        System.out.printf("%nConsole API: %d/%d testes passaram%n", total - falhas, total);
        if (falhas > 0) System.exit(1);
    }

    static String tx(String id, String sender, String recipient, int amount) {
        return """
            {"transaction_id":"%s","transaction_revision":1,"sender_id":"%s","recipient_id":"%s","amount":%d,"currency":"AOA",
             "channel":"MCX_EXPRESS","transaction_type":"TRANSFER","initiation_type":"CUSTOMER_INITIATED","timestamp":"2026-12-01T10:00:00+01:00",
             "context":{"device_signals":{"in_call":true,"remote_access":false,"screen_overlay":false,"sideloaded_app":false}}}""".formatted(id, sender, recipient, amount);
    }

    static void correr() throws Exception {
        // Cinco clientes diferentes enviam para uma conta nova; dois denunciam.
        for (int i = 1; i <= 5; i++) send("POST", "/risk/evaluate", "sandbox-kianda", tx("TX-M" + i, "ACC-C" + i, "ACC-7001", 80_000));
        send("POST", "/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-M1\",\"reported_account_id\":\"ACC-7001\",\"fraud_type\":\"SOCIAL_ENGINEERING\"}");
        send("POST", "/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-M5\",\"reported_account_id\":\"ACC-7001\",\"fraud_type\":\"SOCIAL_ENGINEERING\"}");
        var r = send("POST", "/risk/evaluate", "sandbox-kianda", tx("TX-M6", "ACC-C6", "ACC-7001", 80_000));
        verifica("Conta com 5 remetentes novos e 2 denúncias -> sinalizada", r.body().contains("RECEIVING_SPIKE") && r.body().contains("CORROBORATED_FRAUD_REPORTS"));

        verifica("Sem sessão -> 401", send("GET", "/console/overview", null, null).statusCode() == 401);
        r = send("GET", "/console/overview", "console-analista", null);
        verifica("Overview com totais da instituição", r.statusCode() == 200 && r.body().contains("\"assessments_total\":6") && r.body().contains("\"KIANDA_BANK\""));
        verifica("Overview de outro banco não vê estes dados", send("GET", "/console/overview", "console-mulemba", null).body().contains("\"assessments_total\":0"));

        r = send("GET", "/console/recipients/ACC-7001/network", "console-analista", null);
        verifica("Rede: 6 remetentes, os denunciantes marcados", r.body().split("account_id").length - 1 == 6
                && r.body().contains("{\"account_id\":\"ACC-C1\",\"reported\":true}") && r.body().contains("{\"account_id\":\"ACC-C2\",\"reported\":false}"));
        verifica("Rede avisa que uma ligação não prova fraude", r.body().contains("não prova fraude"));

        String alertas = send("GET", "/console/alerts", "console-analista", null).body();
        String alerta = campo(alertas, "alert_id");
        verifica("Há alertas para a conta", !alerta.isEmpty());

        verifica("Auditor não abre casos -> 403", send("POST", "/console/cases", "console-auditor", "{\"recipient_id\":\"ACC-7001\"}").statusCode() == 403);
        r = send("POST", "/console/cases", "console-analista", "{\"recipient_id\":\"ACC-7001\",\"alert_ids\":[\"" + alerta + "\"],\"priority\":\"HIGH\"}");
        String caso = campo(r.body(), "case_id");
        verifica("Analista abre caso -> 201 OPEN", r.statusCode() == 201 && r.body().contains("\"OPEN\""));
        verifica("Alerta ligado passa a IN_REVIEW", send("GET", "/console/alerts", "console-analista", null).body().contains("\"IN_REVIEW\""));
        verifica("Outro banco não vê o caso -> 404", send("GET", "/console/cases/" + caso, "console-mulemba", null).statusCode() == 404);
        verifica("Nota adicionada", send("POST", "/console/cases/" + caso + "/notes", "console-analista", "{\"text\":\"Cinco remetentes novos em 24 h; dois relatam chamada falsa.\"}").statusCode() == 201);
        verifica("Mudar estado para IN_INVESTIGATION", send("PATCH", "/console/cases/" + caso, "console-analista", "{\"status\":\"IN_INVESTIGATION\"}").body().contains("IN_INVESTIGATION"));
        verifica("Encerrar por PATCH é recusado -> 422", send("PATCH", "/console/cases/" + caso, "console-analista", "{\"status\":\"CLOSED\"}").statusCode() == 422);

        r = send("POST", "/console/cases/" + caso + "/outcomes", "console-gestor", "{\"conclusion\":\"CONFIRMED_FRAUD\",\"justification\":\"curta\"}");
        verifica("Conclusão sem fundamentação -> 422 JUSTIFICATION_REQUIRED", r.statusCode() == 422 && r.body().contains("JUSTIFICATION_REQUIRED"));
        r = send("POST", "/console/cases/" + caso + "/outcomes", "console-analista", "{\"conclusion\":\"CONFIRMED_FRAUD\",\"justification\":\"Dois relatos coincidentes e padrão de conta-mula verificado.\"}");
        verifica("Analista não confirma fraude sozinho -> 403", r.statusCode() == 403);
        r = send("POST", "/console/cases/" + caso + "/outcomes", "console-gestor", "{\"conclusion\":\"CONFIRMED_FRAUD\",\"justification\":\"Dois relatos coincidentes e padrão de conta-mula verificado.\"}");
        verifica("Gestor conclui CONFIRMED_FRAUD -> CLOSED", r.statusCode() == 200 && r.body().contains("\"CLOSED\"") && r.body().contains("USR-GES-01"));
        verifica("Caso encerrado não aceita alterações -> 409", send("POST", "/console/cases/" + caso + "/notes", "console-analista", "{\"text\":\"mais\"}").statusCode() == 409);

        r = send("POST", "/risk/evaluate", "sandbox-kianda", tx("TX-M7", "ACC-C7", "ACC-7001", 80_000));
        verifica("Ciclo de feedback: nova operação vê o incidente confirmado", r.body().contains("RELEVANT_CONFIRMED_INCIDENT"));
        verifica("Perfil do destinatário passa a CONFIRMED_INCIDENT", send("GET", "/console/recipients/ACC-7001", "console-analista", null).body().contains("\"CONFIRMED_INCIDENT\""));

        // Suspeita descartada: as denúncias deixam de pontuar
        send("POST", "/risk/evaluate", "sandbox-kianda", tx("TX-D1", "ACC-D1", "ACC-8002", 30_000));
        send("POST", "/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-D1\",\"reported_account_id\":\"ACC-8002\",\"fraud_type\":\"COMMERCE_SCAM\"}");
        send("POST", "/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-D2\",\"reported_account_id\":\"ACC-8002\",\"fraud_type\":\"COMMERCE_SCAM\"}");
        String c2 = campo(send("POST", "/console/cases", "console-analista", "{\"recipient_id\":\"ACC-8002\"}").body(), "case_id");
        r = send("POST", "/console/cases/" + c2 + "/outcomes", "console-analista", "{\"conclusion\":\"DISMISSED\",\"justification\":\"Loja legítima; os pagamentos foram confirmados pelo banco.\"}");
        verifica("Analista descarta suspeita -> CLOSED", r.statusCode() == 200 && r.body().contains("DISMISSED"));
        r = send("POST", "/risk/evaluate", "sandbox-kianda", tx("TX-D3", "ACC-D3", "ACC-8002", 30_000));
        verifica("Depois de descartada, as denúncias não pontuam", !r.body().contains("CORROBORATED_FRAUD_REPORTS"));

        verifica("Analista não consulta auditoria -> 403", send("GET", "/console/audit-logs", "console-analista", null).statusCode() == 403);
        r = send("GET", "/console/audit-logs", "console-auditor", null);
        verifica("Auditoria regista quem abriu, consultou e concluiu", r.statusCode() == 200 && r.body().contains("CASE_OPENED")
                && r.body().contains("CASE_CONCLUDED") && r.body().contains("RECIPIENT_NETWORK_VIEWED") && r.body().contains("USR-GES-01"));
        verifica("Auditoria de outro banco vazia", send("GET", "/console/audit-logs", "console-mulemba", null).body().equals("{\"data\":[]}"));
    }

    static HttpResponse<String> send(String method, String path, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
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
