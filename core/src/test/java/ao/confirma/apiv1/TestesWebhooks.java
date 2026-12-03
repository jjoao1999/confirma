package ao.confirma.apiv1;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Webhooks (Outbox + HMAC), Smart Notifications e campanhas. Inclui API-T13 e API-T18 do lado do webhook. */
public final class TestesWebhooks {
    static int total = 0, falhas = 0;
    static final HttpClient http = HttpClient.newHttpClient();
    static String base;

    public static void main(String[] a) throws Exception {
        ConfirmaApiV1 api = new ConfirmaApiV1(0, ConfirmaApiV1.sandboxClients(), Clock.fixed(Instant.parse("2026-12-01T09:00:00Z"), ZoneOffset.ofHours(1)));
        api.start();
        base = "http://127.0.0.1:" + api.port() + "/v1";

        // Backend do Kianda Bank (fictício): valida cada webhook e falha de propósito o primeiro pedido.
        WebhookVerifier verifier = new WebhookVerifier("segredo-kianda", 300);
        Map<String, Integer> aceites = new ConcurrentHashMap<>();
        AtomicInteger pedidos = new AtomicInteger();
        HttpServer kianda = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        kianda.createContext("/webhooks/confirma", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int code;
            if (pedidos.incrementAndGet() == 1) code = 500;   // indisponibilidade temporária
            else {
                var h = ex.getRequestHeaders();
                var r = verifier.verify(h.getFirst("X-Confirma-Event-Id"), h.getFirst("X-Confirma-Timestamp"), h.getFirst("X-Confirma-Signature"), body);
                if (r == WebhookVerifier.Result.ACCEPTED) aceites.merge(h.getFirst("X-Confirma-Event-Id"), 1, Integer::sum);
                code = (r == WebhookVerifier.Result.ACCEPTED || r == WebhookVerifier.Result.DUPLICATE) ? 200 : 401;
            }
            ex.sendResponseHeaders(code, -1); ex.close();
        });
        HttpServer quebrado = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        quebrado.createContext("/", ex -> { ex.sendResponseHeaders(500, -1); ex.close(); });
        kianda.start(); quebrado.start();
        api.registerWebhook("KIANDA_BANK", "http://127.0.0.1:" + kianda.getAddress().getPort() + "/webhooks/confirma", "segredo-kianda");
        api.registerWebhook("BANCO_MULEMBA", "http://127.0.0.1:" + quebrado.getAddress().getPort() + "/", "segredo-mulemba");
        try {
            correr(api, verifier, aceites);
        } finally { api.stop(); kianda.stop(0); quebrado.stop(0); }
        System.out.printf("%nWebhooks e notificações: %d/%d testes passaram%n", total - falhas, total);
        if (falhas > 0) System.exit(1);
    }

    static void correr(ConfirmaApiV1 api, WebhookVerifier verifier, Map<String, Integer> aceites) throws Exception {
        // Falsa atualização -> alerta + SECURITY_ALERT para esse cliente
        post("/risk/evaluate", "sandbox-kianda", """
            {"transaction_id":"TX-W1","transaction_revision":1,"sender_id":"ACC-001","recipient_id":"ACC-W9","amount":300000,"currency":"AOA",
             "channel":"MCX_EXPRESS","transaction_type":"TRANSFER","initiation_type":"CUSTOMER_INITIATED","timestamp":"2026-12-01T02:40:00+01:00",
             "context":{"device_signals":{"remote_access":true}}}""");
        // Pedido de pagamento -> notificação explícita
        post("/risk/evaluate", "sandbox-kianda", """
            {"transaction_id":"TX-W2","transaction_revision":1,"sender_id":"ACC-001","recipient_id":"ACC-W8","amount":35700,"currency":"AOA",
             "channel":"MCX_EXPRESS","transaction_type":"PAYMENT_REQUEST","initiation_type":"THIRD_PARTY_REQUEST","timestamp":"2026-12-01T10:15:00+01:00"}""");
        String n = get("/notifications", "sandbox-kianda").body();
        verifica("SECURITY_ALERT dirigido ao cliente ACC-001", n.contains("\"SECURITY_ALERT\"") && n.contains("\"target_customer_id\":\"ACC-001\"") && n.contains("nunca pedem atualizações"));
        verifica("PAYMENT_REQUEST diz que o dinheiro sai", n.contains("\"PAYMENT_REQUEST\"") && n.contains("35.700,00 Kz") && n.contains("não é um recebimento"));
        verifica("Notificação fica READY_FOR_DELIVERY (o banco aprova e entrega)", n.contains("READY_FOR_DELIVERY"));
        verifica("Sem scope notifications:read -> 403", get("/notifications", "sandbox-kianda-readonly").statusCode() == 403);

        // Campanha: 9 denúncias não chegam; a 10.ª publica; a 11.ª não duplica
        for (int i = 1; i <= 9; i++) post("/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-C" + i + "\",\"reported_account_id\":\"ACC-X" + i + "\",\"fraud_type\":\"FAKE_APP_UPDATE\"}");
        verifica("9 denúncias em 6 h: ainda sem campanha", !get("/notifications", "sandbox-kianda").body().contains("FRAUD_CAMPAIGN"));
        post("/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-C10\",\"reported_account_id\":\"ACC-X10\",\"fraud_type\":\"FAKE_APP_UPDATE\"}");
        post("/fraud/reports", "sandbox-kianda", "{\"transaction_id\":\"TX-C11\",\"reported_account_id\":\"ACC-X11\",\"fraud_type\":\"FAKE_APP_UPDATE\"}");
        n = get("/notifications", "sandbox-kianda").body();
        verifica("10.ª denúncia publica campanha FRAUD_CAMPAIGN", n.contains("FRAUD_CAMPAIGN") && n.contains("atualizar o Multicaixa Express"));
        verifica("Uma só campanha por tipo em 6 h", n.split("FRAUD_CAMPAIGN").length - 1 == 1);
        verifica("Outro banco não vê estas notificações", get("/notifications", "sandbox-mulemba").body().equals("{\"data\":[]}"));

        // Entrega: espera até tudo estar entregue
        List<Outbox.Event> evs = api.outbox().events("KIANDA_BANK");
        long fim = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < fim && evs.stream().anyMatch(e -> e.status() != Outbox.Status.DELIVERED)) { Thread.sleep(100); evs = api.outbox().events("KIANDA_BANK"); }
        Set<String> tipos = new TreeSet<>();
        evs.forEach(e -> tipos.add(e.eventType()));
        verifica("Eventos gerados: alerta, notificação, campanha", tipos.containsAll(Set.of("risk.alert.created", "notification.ready", "security.campaign.published")));
        verifica("Todos os eventos entregues ao Kianda Bank (" + evs.size() + ")", evs.stream().allMatch(e -> e.status() == Outbox.Status.DELIVERED));
        verifica("O primeiro evento foi reenviado depois de um 500", evs.get(0).attempts() >= 2);
        verifica("Cada evento processado uma só vez pelo banco", aceites.size() == evs.size() && aceites.values().stream().allMatch(v -> v == 1));

        // Verificador do banco
        String corpo = "{\"event_id\":\"EVT-X\"}";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String assinatura = "sha256=" + Outbox.sign("segredo-kianda".getBytes(StandardCharsets.UTF_8), ts + "." + corpo);
        verifica("API-T13 assinatura inválida -> rejeitado", verifier.verify("EVT-X", ts, "sha256=00ff", corpo) == WebhookVerifier.Result.INVALID_SIGNATURE);
        verifica("Corpo alterado depois de assinado -> rejeitado", verifier.verify("EVT-X", ts, assinatura, corpo + " ") == WebhookVerifier.Result.INVALID_SIGNATURE);
        String velho = String.valueOf(Instant.now().getEpochSecond() - 3600);
        verifica("Timestamp antigo (repetição) -> rejeitado", verifier.verify("EVT-Y", velho, "sha256=" + Outbox.sign("segredo-kianda".getBytes(StandardCharsets.UTF_8), velho + "." + corpo), corpo) == WebhookVerifier.Result.STALE_TIMESTAMP);
        verifica("Assinatura válida -> aceite", verifier.verify("EVT-X", ts, assinatura, corpo) == WebhookVerifier.Result.ACCEPTED);
        verifica("API-T18 mesmo evento outra vez -> DUPLICATE", verifier.verify("EVT-X", ts, assinatura, corpo) == WebhookVerifier.Result.DUPLICATE);

        // Endpoint sempre em erro -> DEAD depois das tentativas, sem perder o evento
        post("/fraud/reports", "sandbox-mulemba", "{\"transaction_id\":\"TX-MU1\",\"reported_account_id\":\"ACC-MU\",\"fraud_type\":\"PHISHING\"}");
        post("/fraud/reports", "sandbox-mulemba", "{\"transaction_id\":\"TX-MU2\",\"reported_account_id\":\"ACC-MU\",\"fraud_type\":\"PHISHING\"}");
        fim = System.currentTimeMillis() + 10000;
        List<Outbox.Event> mu = api.outbox().events("BANCO_MULEMBA");
        while (System.currentTimeMillis() < fim && mu.stream().anyMatch(e -> e.status() == Outbox.Status.PENDING)) { Thread.sleep(100); mu = api.outbox().events("BANCO_MULEMBA"); }
        verifica("Endpoint sempre em erro -> DEAD após 6 tentativas, evento guardado", !mu.isEmpty() && mu.stream().allMatch(e -> e.status() == Outbox.Status.DEAD && e.attempts() == 6));
    }

    static HttpResponse<String> post(String path, String token, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> get(String path, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + path)).header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    static void verifica(String nome, boolean ok) {
        total++;
        if (ok) System.out.println("  OK    " + nome);
        else { falhas++; System.out.println("  FALHA " + nome); }
    }
}
