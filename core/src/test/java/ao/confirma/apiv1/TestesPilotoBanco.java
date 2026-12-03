package ao.confirma.apiv1;

import ao.confirma.api.Json;
import ao.confirma.engine.*;
import ao.confirma.retro.AvaliacaoRetrospetiva;
import ao.confirma.retro.MemExchange;

import java.nio.file.*;
import java.time.*;
import java.util.*;

/**
 * Ponte sandbox -> banco real: modo sombra, métricas operacionais, governança de políticas e avaliação retrospetiva.
 * Corre sem rede (MemExchange) e com relógio fixo.
 */
public final class TestesPilotoBanco {
    static int total = 0, falhas = 0;
    static ConfirmaApiV1 api;
    static int seq = 0;

    public static void main(String[] a) throws Exception {
        api = new ConfirmaApiV1(ConfirmaApiV1.sandboxClients(), Clock.fixed(Instant.parse("2026-12-02T09:00:00Z"), ZoneOffset.ofHours(1)));

        System.out.println("Modo sombra");
        int alertasAntes = lista(get("/v1/alerts", "sandbox-kianda"));
        int notifAntes = lista(get("/v1/notifications", "sandbox-kianda"));
        MemExchange r = avaliar("sandbox-kianda", "SHADOW", "ACC-001", "ACC-NOVA-01", 90_000, true, null);
        Map<String, Object> o = json(r);
        verifica("SHADOW avalia normalmente (200) e marca mode=SHADOW", r.status == 200 && "SHADOW".equals(o.get("mode")));
        verifica("SHADOW com acesso remoto continua a dar REVIEW", "REVIEW".equals(o.get("recommendation")));
        verifica("SHADOW não devolve bloco de apresentação ao cliente", o.containsKey("presentation") && o.get("presentation") == null);
        verifica("SHADOW não cria alerta nem notificação", lista(get("/v1/alerts", "sandbox-kianda")) == alertasAntes
                && lista(get("/v1/notifications", "sandbox-kianda")) == notifAntes);
        MemExchange inv = avaliar("sandbox-kianda", "TESTE", "ACC-001", "ACC-002", 1000, false, null);
        verifica("Modo inválido -> 422 INVALID_MODE", inv.status == 422 && inv.response.contains("INVALID_MODE"));
        Map<String, Object> live = json(avaliar("sandbox-kianda", null, "ACC-001", "ACC-002", 20_000, false, null));
        verifica("Sem cabeçalho, o modo é LIVE", "LIVE".equals(live.get("mode")));
        Map<String, Object> ov = json(get("/v1/console/overview", "console-gestor"));
        verifica("Visão geral conta só LIVE e mostra o total em sombra à parte",
                ((Number) ov.get("assessments_total")).intValue() == 1 && ((Number) ov.get("shadow_assessments_total")).intValue() == 1);

        System.out.println("Métricas operacionais");
        Map<String, Object> m0 = json(get("/v1/console/metrics", "console-gestor"));
        verifica("Sem rótulos: deteção nula e aviso de amostra", m0.get("detection_rate") == null && m0.get("sample_warning") != null);
        // 3 burlas (2 REVIEW, 1 ALLOW) e 2 legítimas (1 REVIEW, 1 ALLOW), todas comunicadas pelo banco
        String f1 = id(avaliar("sandbox-kianda", null, "ACC-001", "ACC-NOVA-02", 50_000, true, null));
        String f2 = id(avaliar("sandbox-kianda", null, "ACC-001", "ACC-NOVA-03", 50_000, true, null));
        String f3 = id(avaliar("sandbox-kianda", null, "ACC-001", "ACC-002", 10_000, false, null));
        String l1 = id(avaliar("sandbox-kianda", null, "ACC-001", "ACC-NOVA-04", 40_000, true, null));
        String l2 = id(avaliar("sandbox-kianda", null, "ACC-001", "ACC-002", 12_000, false, null));
        outcome(f1, "CONFIRMED"); outcome(f2, "SUSPECTED"); outcome(f3, "CONFIRMED"); outcome(l1, "LEGITIMATE"); outcome(l2, "LEGITIMATE");
        Map<String, Object> m1 = json(get("/v1/console/metrics?mode=LIVE", "console-gestor"));
        verifica("Deteção = 2/3 burlas com aviso ou revisão (66,7%)", num(m1, "detection_rate") == 66.7);
        verifica("Precisão da revisão = 2/3 (66,7%)", num(m1, "review_precision") == 66.7);
        verifica("Falsos alarmes = 1/2 legítimas (50%)", num(m1, "false_alarm_rate") == 50.0);
        verifica("Cobertura de rótulos = 5/6 avaliações LIVE", num(m1, "label_coverage") == 83.3);
        outcome(l1, "INCONCLUSIVE");
        Map<String, Object> m2 = json(get("/v1/console/metrics?mode=LIVE", "console-gestor"));
        verifica("INCONCLUSIVE retira o rótulo (falsos alarmes passam a 0%)", num(m2, "false_alarm_rate") == 0.0);
        Map<String, Object> ms = json(get("/v1/console/metrics?mode=SHADOW", "console-gestor"));
        verifica("Filtro SHADOW conta só a avaliação em sombra", ((Number) ms.get("assessments_total")).intValue() == 1);
        verifica("Filtro inválido -> 422", get("/v1/console/metrics?mode=XPTO", "console-gestor").status == 422);

        System.out.println("Governança de políticas");
        Map<String, Object> pol = json(get("/v1/console/policies", "console-analista"));
        verifica("Política ativa é 1.0-sandbox, com limiares 30/60", "1.0-sandbox".equals(((Map<?, ?>) pol.get("active")).get("version"))
                && ((Number) ((Map<?, ?>) pol.get("active")).get("warn_min")).intValue() == 30);
        MemExchange pr = post("/v1/console/policies", "console-analista", Map.of("changes", Map.of("warn_min", 25),
                "justification", "Retrospetiva mostra burlas de engenharia social abaixo do aviso."));
        Map<String, Object> prop = json(pr);
        verifica("Analista propõe: 201, PROPOSED, versão 1.1-sandbox", pr.status == 201 && "PROPOSED".equals(prop.get("status")) && "1.1-sandbox".equals(prop.get("version")));
        verifica("Proposta traz pré-visualização do impacto", ((Number) ((Map<?, ?>) prop.get("impact_preview")).get("assessments_replayed")).intValue() >= 7);
        verifica("Justificação curta -> 422", post("/v1/console/policies", "console-analista", Map.of("changes", Map.of("warn_min", 25), "justification", "curta")).status == 422);
        MemExchange fora = post("/v1/console/policies", "console-analista", Map.of("changes", Map.of("review_min", 95), "justification", "Testar o limite superior permitido pela política."));
        verifica("Fora dos limites -> 422 POLICY_OUT_OF_BOUNDS", fora.status == 422 && fora.response.contains("POLICY_OUT_OF_BOUNDS"));
        MemExchange desc = post("/v1/console/policies", "console-analista", Map.of("changes", Map.of("weights", Map.of("SIGNO", 10)), "justification", "Fator inventado não deve ser aceite pela API."));
        verifica("Fator desconhecido -> 422", desc.status == 422);
        verifica("Analista não aprova -> 403", post("/v1/console/policies/1.1-sandbox/approve", "console-analista", Map.of("justification", "Aprovar a minha própria proposta já.")).status == 403);
        Map<String, Object> pg = json(post("/v1/console/policies", "console-gestor", Map.of("changes", Map.of("weights", Map.of("CUSTOMER_IN_CALL", 15)),
                "justification", "Chamadas em curso pesam mais nas burlas de engenharia social.")));
        MemExchange self = post("/v1/console/policies/" + pg.get("version") + "/approve", "console-gestor", Map.of("justification", "Aprovo a proposta que eu próprio fiz."));
        verifica("Quem propõe não decide -> 409 SELF_APPROVAL_FORBIDDEN", self.status == 409 && self.response.contains("SELF_APPROVAL_FORBIDDEN"));
        MemExchange ap = post("/v1/console/policies/1.1-sandbox/approve", "console-gestor", Map.of("justification", "Impacto pequeno na fricção, ganho em deteção. Aprovado."));
        verifica("Gestor aprova a proposta do analista -> ACTIVE", ap.status == 200 && "ACTIVE".equals(json(ap).get("status")));
        Map<String, Object> nova = json(avaliar("sandbox-kianda", null, "ACC-001", "ACC-002", 15_000, false, null));
        verifica("Avaliações novas usam 1.1-sandbox", "1.1-sandbox".equals(nova.get("policy_version")));
        Map<String, Object> velha = json(get("/v1/assessments/" + f1, "sandbox-kianda"));
        verifica("Avaliações antigas mantêm 1.0-sandbox", "1.0-sandbox".equals(velha.get("policy_version")));
        verifica("Decidir de novo -> 409 POLICY_NOT_PENDING", post("/v1/console/policies/1.1-sandbox/reject", "console-gestor-2",
                Map.of("justification", "Tentativa de rejeitar depois de aprovada.")).status == 409);
        MemExchange velhaBase = post("/v1/console/policies/" + pg.get("version") + "/approve", "console-gestor-2", Map.of("justification", "Aprovo a proposta do colega gestor."));
        verifica("Proposta feita sobre versão antiga -> 409 POLICY_BASE_OUTDATED", velhaBase.status == 409 && velhaBase.response.contains("POLICY_BASE_OUTDATED"));
        Map<String, Object> mul = json(avaliar("sandbox-mulemba", null, "ACC-900", "ACC-901", 15_000, false, null));
        verifica("Política do Kianda não muda o Banco Mulemba (fictício)", "1.0-sandbox".equals(mul.get("policy_version")));
        String audit = get("/v1/console/audit-logs", "console-auditor").response;
        verifica("Auditoria regista proposta e aprovação", audit.contains("POLICY_PROPOSED") && audit.contains("POLICY_APPROVED"));
        Policy semPeso = new Policy("t", 30, 60, null, null, Map.of("DEVICE_COMPROMISED", 0));
        Assessment g = new RiskEngine(semPeso).evaluate(Signals.builder("TX-G").type(Signals.TransactionType.TRANSFER).amount(1000.0)
                .knownRecipient(true).remoteAccess(true).build());
        verifica("Guardrail: mesmo com peso 0, acesso remoto vai a REVIEW", g.recommendation() == Assessment.Recommendation.REVIEW);

        System.out.println("Botão Denunciar na app");
        String v1 = id(avaliar("sandbox-kianda", null, "ACC-V01", "ACC-MULA-T", 30_000, false, null));
        String v2 = id(avaliar("sandbox-kianda", null, "ACC-V02", "ACC-MULA-T", 45_000, false, null));
        int nAntes = lista(get("/v1/notifications", "sandbox-kianda"));
        MemExchange rIn = post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", v1, "fraud_type", "SOCIAL_ENGINEERING"));
        Map<String, Object> dIn = json(rIn);
        verifica("Denúncia na app: 201, origem IN_APP, ligada à operação", rIn.status == 201 && "IN_APP".equals(dIn.get("source"))
                && Boolean.TRUE.equals(dIn.get("linked_to_transaction")));
        verifica("A conta denunciada vem da operação, não do cliente", "ACC-MULA-T".equals(dIn.get("reported_account_id")));
        verifica("Uma denúncia sozinha fica UNVERIFIED", "UNVERIFIED".equals(dIn.get("verification_status")));
        verifica("Resposta não expõe quem denunciou", !rIn.response.contains("ACC-V01"));
        verifica("Cliente recebe confirmação (REPORT_RECEIVED)", lista(get("/v1/notifications", "sandbox-kianda")) == nAntes + 1
                && get("/v1/notifications", "sandbox-kianda").response.contains("REPORT_RECEIVED"));
        MemExchange dup = post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", v1, "fraud_type", "SOCIAL_ENGINEERING"));
        verifica("Denunciar a mesma operação duas vezes -> 200 ALREADY_REPORTED", dup.status == 200 && dup.response.contains("ALREADY_REPORTED"));
        verifica("Operação inexistente -> 404", post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", "CFM-999999", "fraud_type", "OTHER")).status == 404);
        verifica("Outro banco não denuncia operação do Kianda -> 404", post2("/v1/fraud/reports/in-app", "sandbox-mulemba", Map.of("assessment_id", v2, "fraud_type", "OTHER")).status == 404);
        verifica("fraud_type inválido -> 422", post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", v2, "fraud_type", "XPTO")).status == 422);
        post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", v2, "fraud_type", "SOCIAL_ENGINEERING"));
        verifica("Segunda vítima denuncia -> conta FLAGGED", "FLAGGED".equals(json(get("/v1/recipients/ACC-MULA-T/risk", "sandbox-kianda")).get("profile_status")));
        Map<String, Object> v3 = json(avaliar("sandbox-kianda", null, "ACC-V03", "ACC-MULA-T", 25_000, false, null));
        verifica("Terceira vítima já recebe o fator de denúncias corroboradas", ((List<?>) v3.get("risk_factors")).contains("CORROBORATED_FRAUD_REPORTS"));
        Map<?, ?> rd = (Map<?, ?>) json(get("/v1/console/metrics", "console-gestor")).get("report_delay");
        verifica("Métricas mostram o tempo até à denúncia na app", rd.containsKey("IN_APP")
                && ((Number) ((Map<?, ?>) rd.get("IN_APP")).get("reports")).intValue() == 2);

        System.out.println("Proteção de contas estabelecidas");
        String lj1 = id(avaliar("sandbox-kianda", null, "ACC-B01", "ACC-LOJA-01", 9_000, false, null));
        String lj2 = id(avaliar("sandbox-kianda", null, "ACC-B02", "ACC-LOJA-01", 7_000, false, null));
        post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", lj1, "fraud_type", "COMMERCE_SCAM"));
        Map<String, Object> rp2 = json(post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", lj2, "fraud_type", "COMMERCE_SCAM")));
        verifica("Comerciante com 2 denúncias: ficam PENDING_ANALYST_REVIEW", "PENDING_ANALYST_REVIEW".equals(rp2.get("verification_status")));
        verifica("Comerciante não fica FLAGGED só por denúncias", "NO_KNOWN_INDICATORS".equals(json(get("/v1/recipients/ACC-LOJA-01/risk", "sandbox-kianda")).get("profile_status")));
        verifica("Alerta REPORTS_ON_ESTABLISHED_ACCOUNT para o analista", contar(get("/v1/alerts?limit=100", "sandbox-kianda"), "REPORTS_ON_ESTABLISHED_ACCOUNT", "ACC-LOJA-01") == 1);
        String lj3 = id(avaliar("sandbox-kianda", null, "ACC-B03", "ACC-LOJA-01", 8_000, false, null));
        post("/v1/fraud/reports", "sandbox-kianda", Map.of("reported_account_id", "ACC-LOJA-01", "transaction_id", "TX-OUTRA", "fraud_type", "COMMERCE_SCAM"));
        verifica("Terceira denúncia não duplica o alerta", contar(get("/v1/alerts?limit=100", "sandbox-kianda"), "REPORTS_ON_ESTABLISHED_ACCOUNT", "ACC-LOJA-01") == 1);
        Map<String, Object> cli = json(avaliar("sandbox-kianda", null, "ACC-B04", "ACC-LOJA-01", 6_000, false, null));
        verifica("Cliente seguinte da loja não recebe pontos por denúncias", !((List<?>) cli.get("risk_factors")).contains("CORROBORATED_FRAUD_REPORTS"));
        String caso = (String) json(post("/v1/console/cases", "console-analista", Map.of("recipient_id", "ACC-LOJA-01"))).get("case_id");
        post("/v1/console/cases/" + caso + "/outcomes", "console-gestor", Map.of("conclusion", "DISMISSED", "justification", "Atraso de entrega confirmado com a loja; não é burla."));
        String repLoja = get("/v1/fraud/reports/" + rp2.get("report_id"), "sandbox-kianda").response;
        verifica("Analista arquiva: denúncias passam a DISMISSED e o alerta fecha", repLoja.contains("\"DISMISSED\"")
                && contarAbertos(get("/v1/alerts?limit=100", "sandbox-kianda"), "ACC-LOJA-01") == 0);
        api.registerMerchant("KIANDA_BANK", "ACC-LOJA-02");
        String lk1 = id(avaliar("sandbox-kianda", null, "ACC-B05", "ACC-LOJA-02", 9_000, false, null));
        String lk2 = id(avaliar("sandbox-kianda", null, "ACC-B06", "ACC-LOJA-02", 9_000, false, null));
        post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", lk1, "fraud_type", "COMMERCE_SCAM"));
        Map<String, Object> rk = json(post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", lk2, "fraud_type", "COMMERCE_SCAM")));
        String caso2 = (String) json(post("/v1/console/cases", "console-analista", Map.of("recipient_id", "ACC-LOJA-02"))).get("case_id");
        post("/v1/console/cases/" + caso2 + "/outcomes", "console-gestor", Map.of("conclusion", "CONFIRMED_FRAUD", "justification", "Loja falsa: recebeu e não entregou a vários clientes."));
        verifica("Gestor confirma: denúncias CORROBORATED e conta CONFIRMED_INCIDENT",
                get("/v1/fraud/reports/" + rk.get("report_id"), "sandbox-kianda").response.contains("CORROBORATED")
                && "CONFIRMED_INCIDENT".equals(json(get("/v1/recipients/ACC-LOJA-02/risk", "sandbox-kianda")).get("profile_status")));
        // conta de pessoa com 8 pagadores habituais há mais de 14 dias
        for (int k = 1; k <= 8; k++) {
            String aid = id(avaliarEm("ACC-H0" + k, "ACC-POPULAR", 5_000, "2026-11-10T10:00:00+01:00"));
            outcome(aid, "LEGITIMATE");
        }
        String pa = id(avaliar("sandbox-kianda", null, "ACC-H11", "ACC-POPULAR", 5_000, false, null));
        String pb = id(avaliar("sandbox-kianda", null, "ACC-H12", "ACC-POPULAR", 5_000, false, null));
        post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", pa, "fraud_type", "OTHER"));
        Map<String, Object> pr2 = json(post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", pb, "fraud_type", "OTHER")));
        verifica("Pessoa com 8 pagadores habituais (14+ dias) também é protegida", "PENDING_ANALYST_REVIEW".equals(pr2.get("verification_status")));
        String mn1 = id(avaliar("sandbox-kianda", null, "ACC-H21", "ACC-MULA-NOVA", 5_000, false, null));
        String mn2 = id(avaliar("sandbox-kianda", null, "ACC-H22", "ACC-MULA-NOVA", 5_000, false, null));
        post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", mn1, "fraud_type", "SOCIAL_ENGINEERING"));
        verifica("Conta nova continua a corroborar com 2 denúncias", "CORROBORATED".equals(json(post2("/v1/fraud/reports/in-app", "sandbox-kianda",
                Map.of("assessment_id", mn2, "fraud_type", "SOCIAL_ENGINEERING"))).get("verification_status")));

        System.out.println("Conta reativada (v1.6, experimental)");
        for (int k = 1; k <= 8; k++) outcome(id(avaliarEm("ACC-R0" + k, "ACC-ACORDOU", 5_000, "2026-10-20T10:00:00+01:00")), "LEGITIMATE");
        String ra1 = id(avaliar("sandbox-kianda", null, "ACC-R11", "ACC-ACORDOU", 40_000, false, null));
        String ra2 = id(avaliar("sandbox-kianda", null, "ACC-R12", "ACC-ACORDOU", 40_000, false, null));
        verifica("Desligado por omissão: conta parada que acorda continua protegida", !ConfirmaApiV1.REACTIVATION_CHECK && api.established("KIANDA_BANK", "ACC-ACORDOU"));
        ConfirmaApiV1.REACTIVATION_CHECK = true;
        verifica("Ligado: conta parada 30+ dias que volta a receber deixa de ser estabelecida", api.reactivated("ACC-ACORDOU") && !api.established("KIANDA_BANK", "ACC-ACORDOU"));
        post2("/v1/fraud/reports/in-app", "sandbox-kianda", Map.of("assessment_id", ra1, "fraud_type", "SOCIAL_ENGINEERING"));
        verifica("Ligado: duas denúncias corroboram como numa conta nova", "CORROBORATED".equals(json(post2("/v1/fraud/reports/in-app", "sandbox-kianda",
                Map.of("assessment_id", ra2, "fraud_type", "SOCIAL_ENGINEERING"))).get("verification_status")));
        verifica("Conta com recebimentos contínuos não é reativada", !api.reactivated("ACC-LOJA-01"));
        ConfirmaApiV1.REACTIVATION_CHECK = false;

        Signals.Builder base = Signals.builder("TX-L").type(Signals.TransactionType.TRANSFER).amount(1000.0).knownRecipient(false)
                .recipientStatus(Signals.RecipientStatus.NO_KNOWN_INDICATORS).corroboratedReports(0).linkedAppReports(1);
        verifica("Fator da denúncia na app desligado na política base", !new RiskEngine().evaluate(base.build()).riskFactors().stream()
                .anyMatch(f -> f.code().equals("LINKED_APP_REPORT")));
        Policy comApp = new Policy("t2", 30, 60, null, null, Map.of("LINKED_APP_REPORT", 10));
        verifica("Com política aprovada, a denúncia na app soma 10 pontos", new RiskEngine(comApp).evaluate(base.build()).recipientScore() == 15);
        verifica("Nunca conta contra comerciantes", new RiskEngine(comApp).evaluate(base.merchantProfile(true).build()).recipientScore() == 5);
        verifica("Peso acima de 15 é recusado (uma denúncia sozinha não leva a revisão)",
                !new Policy("t3", 30, 60, null, null, Map.of("LINKED_APP_REPORT", 20)).validate().isEmpty());

        System.out.println("Avaliação retrospetiva");
        Path d1 = Files.createTempDirectory("retro1"), d2 = Files.createTempDirectory("retro2");
        ao.confirma.retro.ExportacaoKianda.main(new String[]{"4242", d1.toString()});
        ao.confirma.retro.ExportacaoKianda.main(new String[]{"4242", d2.toString()});
        verifica("Exportação sintética é determinística (mesma semente, mesmo ficheiro)",
                Files.mismatch(d1.resolve("transacoes.csv"), d2.resolve("transacoes.csv")) == -1);
        AvaliacaoRetrospetiva ret = new AvaliacaoRetrospetiva().correr(d1);
        Map<String, Object> mr = ret.metricas();
        long burlasNoFicheiro = Files.readAllLines(d1.resolve("transacoes.csv")).stream().filter(l -> l.contains(",FRAUD,")).count();
        verifica("Todas as burlas são medidas (mulas só depois do aquecimento)", ((Number) mr.get("burlas")).longValue() == burlasNoFicheiro);
        verifica("Fricção nas legítimas abaixo de 5%", 100.0 * ((Number) mr.get("falsos_alarmes_warn_mais")).longValue() / ((Number) mr.get("legitimas")).longValue() < 5);
        verifica("Relatório marca o ambiente simulado", ret.relatorio("x").contains("ambiente simulado"));

        System.out.println();
        System.out.println("Piloto com banco: " + (total - falhas) + "/" + total + " testes passaram");
        if (falhas > 0) System.exit(1);
    }

    // ---------------------------------------------------------------------------------------------
    static MemExchange avaliar(String token, String mode, String sender, String recipient, double amount, boolean remote, Double ratio) throws Exception {
        String tx = "TX-PB-" + (++seq);
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("device_reference", "DEV-" + sender);
        ctx.put("device_signals", Map.of("in_call", false, "remote_access", remote, "screen_overlay", false, "sideloaded_app", false));
        if (ratio != null) ctx.put("balance_ratio", ratio);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("transaction_id", tx); b.put("transaction_revision", 1); b.put("sender_id", sender); b.put("recipient_id", recipient);
        b.put("amount", amount); b.put("currency", "AOA"); b.put("transaction_type", "TRANSFER"); b.put("initiation_type", "CUSTOMER_INITIATED");
        b.put("channel", "MCX_EXPRESS"); b.put("timestamp", "2026-12-02T10:00:00+01:00"); b.put("context", ctx);
        List<String> h = new ArrayList<>(List.of("Authorization", "Bearer " + token, "Content-Type", "application/json"));
        if (mode != null) { h.add("X-Confirma-Mode"); h.add(mode); }
        MemExchange x = new MemExchange("POST", "/v1/risk/evaluate", Json.stringify(b), h.toArray(String[]::new));
        api.handle(x);
        return x;
    }

    static MemExchange avaliarEm(String sender, String recipient, double amount, String ts) throws Exception {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("transaction_id", "TX-PB-" + (++seq)); b.put("transaction_revision", 1); b.put("sender_id", sender); b.put("recipient_id", recipient);
        b.put("amount", amount); b.put("currency", "AOA"); b.put("transaction_type", "TRANSFER"); b.put("initiation_type", "CUSTOMER_INITIATED");
        b.put("channel", "MCX_EXPRESS"); b.put("timestamp", ts); b.put("context", Map.of("device_reference", "DEV-" + sender));
        MemExchange x = new MemExchange("POST", "/v1/risk/evaluate", Json.stringify(b), "Authorization", "Bearer sandbox-kianda");
        api.handle(x);
        return x;
    }

    static long contar(MemExchange x, String type, String acc) {
        return ((List<?>) json(x).get("data")).stream().map(o -> (Map<?, ?>) o)
                .filter(m -> type.equals(m.get("alert_type")) && acc.equals(m.get("recipient_id"))).count();
    }

    static long contarAbertos(MemExchange x, String acc) {
        return ((List<?>) json(x).get("data")).stream().map(o -> (Map<?, ?>) o)
                .filter(m -> acc.equals(m.get("recipient_id")) && !"CLOSED".equals(m.get("status"))).count();
    }

    static void outcome(String assessmentId, String cls) throws Exception {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("transaction_id", "TX"); b.put("assessment_id", assessmentId); b.put("bank_decision", "APPROVE");
        b.put("transaction_status", "EXECUTED"); b.put("event_id", "EV-" + assessmentId + "-" + cls); b.put("timestamp", "2026-12-02T11:00:00+01:00");
        b.put("fraud_classification", cls);
        MemExchange x = new MemExchange("POST", "/v1/transactions/outcomes", Json.stringify(b), "Authorization", "Bearer sandbox-kianda");
        api.handle(x);
        if (x.status >= 300) throw new IllegalStateException(x.response);
    }

    static MemExchange post(String path, String token, Map<String, Object> body) throws Exception {
        MemExchange x = new MemExchange("POST", path, Json.stringify(body), "Authorization", "Bearer " + token, "Content-Type", "application/json");
        api.handle(x);
        return x;
    }

    static MemExchange post2(String path, String token, Map<String, Object> body) throws Exception {
        MemExchange x = new MemExchange("POST", path, Json.stringify(body), "Authorization", "Bearer " + token, "Content-Type", "application/json");
        api.handle(x);
        return x;
    }

    static MemExchange get(String path, String token) throws Exception {
        MemExchange x = new MemExchange("GET", path, null, "Authorization", "Bearer " + token);
        api.handle(x);
        return x;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> json(MemExchange x) { return (Map<String, Object>) Json.parse(x.response); }
    static String id(MemExchange x) { return (String) json(x).get("assessment_id"); }
    static double num(Map<String, Object> m, String k) { return m.get(k) == null ? Double.NaN : ((Number) m.get(k)).doubleValue(); }
    static int lista(MemExchange x) { return ((List<?>) json(x).get("data")).size(); }

    static void verifica(String nome, boolean ok) {
        total++;
        if (ok) System.out.println("  OK    " + nome);
        else { falhas++; System.out.println("  FALHA " + nome); }
    }
}
