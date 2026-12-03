package ao.confirma.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/** Testes de ponta a ponta: arranca a API numa porta livre e faz pedidos HTTP reais. */
public final class TestesApi {

    static final String KIANDA = "demo-kianda-bank", MULEMBA = "demo-banco-mulemba";
    static final String CONTA_MULA = "a".repeat(64), CONTA_NORMAL = "b".repeat(64);
    static int total = 0, falhas = 0;
    static HttpClient cliente = HttpClient.newHttpClient();
    static String base;

    public static void main(String[] args) throws Exception {
        Clock relogio = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.ofHours(1));
        ServidorApi api = new ServidorApi(0, Map.of(KIANDA, "KIANDA_BANK", MULEMBA, "BANCO_MULEMBA"), relogio);
        api.iniciar();
        base = "http://127.0.0.1:" + api.porta() + "/v1";
        try {
            correr();
        } finally {
            api.parar();
        }
        System.out.printf("%d/%d testes da API passaram%n", total - falhas, total);
        if (falhas > 0) System.exit(1);
    }

    static void correr() throws Exception {
        // Estado, sem autenticação
        var r = get("/estado", null);
        verifica("estado 200", r.statusCode() == 200 && r.body().contains("\"OK\""));

        // Sem token -> 401
        verifica("sem token = 401", post("/avaliacoes", null, "k0", avaliacao(CONTA_NORMAL, false, false)).statusCode() == 401);

        // Sem Idempotency-Key -> 400
        verifica("sem Idempotency-Key = 400", post("/avaliacoes", KIANDA, null, avaliacao(CONTA_NORMAL, false, false)).statusCode() == 400);

        // Pedido inválido -> 400
        verifica("hash inválido = 400", post("/avaliacoes", KIANDA, "k-x", avaliacao("123", false, false)).statusCode() == 400);

        // Operação normal -> PERMITIR
        r = post("/avaliacoes", KIANDA, "k1", avaliacao(CONTA_NORMAL, false, false));
        Map<String, Object> m = json(r);
        verifica("operação normal = PERMITIR", r.statusCode() == 200 && "PERMITIR".equals(m.get("decisao")));

        // Idempotência: mesma chave -> mesma resposta
        var r2 = post("/avaliacoes", KIANDA, "k1", avaliacao(CONTA_NORMAL, true, true));
        verifica("idempotência devolve a mesma resposta", r2.body().equals(r.body()));

        // Cliente em chamada a enviar para conta nova com montante alto: o padrão de chamada falsa
        r = post("/avaliacoes", KIANDA, "k2", avaliacao(CONTA_MULA, true, false));
        m = json(r);
        verifica("chamada falsa sem rede = pelo menos AVISAR", List.of("AVISAR", "PAUSAR", "CONFIRMAR", "BLOQUEAR").contains(m.get("decisao")));

        // Rede: o Banco Mulemba e o Kianda Bank confirmam a mesma conta -> regra fixa (vários bancos)
        r = post("/denuncias", MULEMBA, null, "{\"tipo_alvo\":\"CONTA\",\"alvo_hash\":\"" + CONTA_MULA + "\",\"vetor\":\"CHAMADA_FALSA\",\"origem\":\"EQUIPA_FRAUDE_BANCO\",\"perdeu_dinheiro\":true}");
        m = json(r);
        verifica("denúncia da equipa de fraude = CONFIRMADA", r.statusCode() == 201 && "CONFIRMADA".equals(m.get("estado")));
        String idDen = (String) m.get("denuncia_id");
        r = post("/avaliacoes", KIANDA, "k3", avaliacao(CONTA_MULA, false, false));
        m = json(r);
        verifica("conta confirmada noutro banco aparece na avaliação", r.body().contains("BENEFICIARIO_CONFIRMADO"));
        post("/denuncias", KIANDA, null, "{\"tipo_alvo\":\"CONTA\",\"alvo_hash\":\"" + CONTA_MULA + "\",\"vetor\":\"CHAMADA_FALSA\",\"origem\":\"EQUIPA_FRAUDE_BANCO\"}");
        r = post("/avaliacoes", KIANDA, "k4", avaliacao(CONTA_MULA, false, false));
        m = json(r);
        verifica("confirmada em 2 bancos = pelo menos CONFIRMAR",
                List.of("CONFIRMAR", "BLOQUEAR").contains(m.get("decisao")) && r.body().contains("BENEFICIARIO_CONFIRMADO_VARIOS_BANCOS"));

        // Consultar denúncia
        r = get("/denuncias/" + idDen, KIANDA);
        verifica("consultar denúncia = 200", r.statusCode() == 200 && r.body().contains(idDen));
        verifica("denúncia inexistente = 404", get("/denuncias/den_999", KIANDA).statusCode() == 404);

        // App de acesso remoto -> BLOQUEAR por regra fixa
        r = post("/avaliacoes", KIANDA, "k5", avaliacao(CONTA_NORMAL, false, false).replace("\"acesso_remoto_ativo\":false", "\"acesso_remoto_ativo\":true"));
        m = json(r);
        verifica("acesso remoto = BLOQUEAR", "BLOQUEAR".equals(m.get("decisao")) && "ACESSO_REMOTO_EM_SAIDA".equals(m.get("regra_fixa_aplicada")));

        // Decisão do cliente
        String idAv = (String) m.get("avaliacao_id");
        verifica("decisão do cliente = 204", post("/decisoes-cliente", KIANDA, null, "{\"avaliacao_id\":\"" + idAv + "\",\"escolha\":\"CANCELOU\"}").statusCode() == 204);
        verifica("decisão de avaliação inexistente = 404", post("/decisoes-cliente", KIANDA, null, "{\"avaliacao_id\":\"av_x\",\"escolha\":\"CANCELOU\"}").statusCode() == 404);

        // Verificação de contacto: sem registo, depois com registo
        r = post("/verificacoes-contacto", KIANDA, null, "{\"cliente_id\":\"KB-0042\",\"canal\":\"CHAMADA\"}");
        verifica("sem contacto registado = SEM_REGISTO", r.body().contains("SEM_REGISTO"));
        verifica("registar contacto = 201", post("/contactos-oficiais", KIANDA, null,
                "{\"cliente_id\":\"KB-0042\",\"canal\":\"CHAMADA\",\"momento\":\"2026-11-30T10:50:00+01:00\",\"referencia\":\"K7Q2\"}").statusCode() == 201);
        r = post("/verificacoes-contacto", KIANDA, null, "{\"cliente_id\":\"KB-0042\",\"canal\":\"CHAMADA\",\"referencia_dita\":\"K7Q2\"}");
        verifica("contacto registado = CONFIRMADO_OFICIAL", r.body().contains("CONFIRMADO_OFICIAL"));
        r = post("/verificacoes-contacto", MULEMBA, null, "{\"cliente_id\":\"KB-0042\",\"canal\":\"CHAMADA\"}");
        verifica("outro banco não vê o contacto", r.body().contains("SEM_REGISTO"));

        // Scanner
        r = post("/analises-mensagem", KIANDA, null, "{\"texto\":\"MULTICAIXA EXPRESS: a sua app será bloqueada hoje. Actualize já em mcx-express-update.xyz\",\"canal\":\"NOTIFICACAO\"}");
        m = json(r);
        verifica("falsa atualização = risco ALTO", "ALTO".equals(m.get("risco")) && r.body().contains("PEDIDO_ATUALIZACAO_APP"));
        r = post("/analises-mensagem", KIANDA, null, "{\"texto\":\"Olá, amanhã passo aí para o almoço.\"}");
        verifica("mensagem normal = risco BAIXO", "BAIXO".equals(json(r).get("risco")));
        r = post("/analises-mensagem", KIANDA, null, "{\"texto\":\"Kianda Bank informa: o seu extracto está disponível em kianda-bank.example\"}");
        verifica("link oficial = sem LINK_NAO_OFICIAL", !r.body().contains("LINK_NAO_OFICIAL"));

        // Domínio denunciado aparece no scanner
        post("/denuncias", KIANDA, null, "{\"tipo_alvo\":\"LINK\",\"dominio\":\"premios-mcx.top\",\"vetor\":\"SMS_WHATSAPP_LINK\"}");
        r = post("/analises-mensagem", KIANDA, null, "{\"texto\":\"Veja premios-mcx.top\"}");
        verifica("domínio denunciado = ALTO", r.body().contains("DOMINIO_DENUNCIADO") && "ALTO".equals(json(r).get("risco")));

        // Campanha: 10 denúncias de falsa atualização em 6 horas -> alerta e sinal na avaliação
        for (int i = 0; i < 10; i++)
            post("/denuncias", i % 2 == 0 ? KIANDA : MULEMBA, null,
                    "{\"tipo_alvo\":\"APP\",\"nome_app\":\"MCX Express Atualizado\",\"vetor\":\"FALSA_ATUALIZACAO\",\"denunciante_id\":\"cli-" + i + "\"}");
        r = get("/alertas?tipo=CAMPANHA", KIANDA);
        verifica("campanha gera alerta", r.body().contains("FALSA_ATUALIZACAO"));
        r = post("/avaliacoes", KIANDA, "k6", avaliacao(CONTA_NORMAL, true, false));
        verifica("v0.3: campanha sem sinal forte não conta", !r.body().contains("CAMPANHA_ATIVA"));
        r = post("/avaliacoes", KIANDA, "k7", avaliacao(CONTA_NORMAL, true, true));
        verifica("v0.3: campanha conta com sinal forte (80%+ do saldo)", r.body().contains("CAMPANHA_ATIVA"));

        // Contestação
        verifica("contestação = 202", post("/contestacoes", KIANDA, null, "{\"denuncia_id\":\"" + idDen + "\",\"motivo\":\"Conta do meu negócio\"}").statusCode() == 202);

        // Caminho desconhecido
        verifica("caminho desconhecido = 404", get("/nada", KIANDA).statusCode() == 404);
    }

    /** Pedido de avaliação: transferência B, 80%+ do saldo opcional, em chamada opcional. */
    static String avaliacao(String hash, boolean emChamada, boolean saldoAlto) {
        return """
            {"referencia_operacao":"KB-TESTE","tipo_operacao":"TRANSFERENCIA","canal":"MCX_EXPRESS",
             "ordenante":{"cliente_id":"KB-0042"},
             "beneficiario":{"tipo_identificador":"TELEMOVEL","identificador_hash":"%s","novo_para_cliente":%s},
             "montante":{"faixa":"B","moeda":"AOA","percentagem_saldo":"%s","multiplo_do_habitual":%s},
             "contexto_dispositivo":{"dispositivo_novo":false,"em_chamada":%s,"app_oficial":true,"acesso_remoto_ativo":false,"ecra_sobreposto":false},
             "autorizacao_pedida_por_terceiro":false,"hora_local":"2026-11-30T11:00:00+01:00"}
            """.formatted(hash, emChamada, saldoAlto ? "MAIS_DE_80" : "ATE_50", emChamada ? "4.0" : "1.0", emChamada);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> json(HttpResponse<String> r) { return (Map<String, Object>) Json.parse(r.body()); }

    static HttpResponse<String> get(String caminho, String token) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + caminho)).GET();
        if (token != null) b.header("Authorization", "Bearer " + token);
        return cliente.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> post(String caminho, String token, String idem, String corpo) throws Exception {
        var b = HttpRequest.newBuilder(URI.create(base + caminho)).POST(HttpRequest.BodyPublishers.ofString(corpo))
                .header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (idem != null) b.header("Idempotency-Key", idem);
        return cliente.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static void verifica(String nome, boolean ok) {
        total++;
        if (!ok) { falhas++; System.out.println("FALHOU: " + nome); }
    }
}
