package ao.confirma.api;

import ao.confirma.motor.Config;
import ao.confirma.motor.MotorRisco;
import ao.confirma.motor.Operacao;
import ao.confirma.motor.Operacao.*;
import ao.confirma.motor.Resultado;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * API Confirma v0.3 — servidor HTTP do próprio JDK, sem dependências.
 * Implementa o contrato confirma-openapi.yaml. Armazenamento em memória (demo).
 *
 * Na demo, a autenticação é um token simples por banco (cabeçalho Authorization: Bearer ...).
 * Em produção: OAuth 2.0 client credentials sobre mTLS, como diz o contrato.
 */
public final class ServidorApi {

    public static final String VERSAO_API = "0.3.0";
    public static final String VERSAO_MODELO = "regras-v0.3";
    static final Pattern HASH = Pattern.compile("^[a-f0-9]{64}$");
    static final Duration JANELA_CONTACTO = Duration.ofMinutes(30);

    private final HttpServer http;
    private final Map<String, String> tokens;          // token -> banco
    private final Clock relogio;
    private final MotorRisco motor = new MotorRisco(Config.V03_P45);
    private final RedeDenuncias rede;
    private final ScannerMensagens scanner;
    private final Map<String, String> idempotencia = new ConcurrentHashMap<>();   // banco|chave -> resposta
    private final Map<String, String> avaliacoes = new ConcurrentHashMap<>();     // id -> banco
    private final Map<String, String> decisoesCliente = new ConcurrentHashMap<>(); // id -> escolha
    private final List<Map<String, Object>> contactos = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong seq = new AtomicLong();
    private final AtomicLong seqAvaliacoes = new AtomicLong();
    private final java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(8);

    public ServidorApi(int porta, Map<String, String> tokens, Clock relogio) throws IOException {
        this.tokens = Map.copyOf(tokens);
        this.relogio = relogio;
        this.rede = new RedeDenuncias(relogio);
        this.scanner = new ScannerMensagens(rede);
        this.http = HttpServer.create(new InetSocketAddress("127.0.0.1", porta), 0);
        this.http.createContext("/v1/", this::tratar);
        this.http.setExecutor(executor);
    }

    public void iniciar() { http.start(); }

    public void parar() { http.stop(0); executor.shutdownNow(); }

    public int porta() { return http.getAddress().getPort(); }

    /** Arranque da demo: porta 8080, dois bancos fictícios. */
    public static void main(String[] args) throws IOException {
        int porta = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        ServidorApi s = new ServidorApi(porta,
                Map.of("demo-kianda-bank", "KIANDA_BANK", "demo-banco-mulemba", "BANCO_MULEMBA"),
                Clock.systemDefaultZone());
        s.iniciar();
        System.out.println("API Confirma " + VERSAO_API + " (" + VERSAO_MODELO + ") em http://127.0.0.1:" + s.porta() + "/v1");
        System.out.println("Bancos fictícios: Bearer demo-kianda-bank | Bearer demo-banco-mulemba");
    }

    // ---------- Encaminhamento ----------
    private void tratar(HttpExchange ex) throws IOException {
        long inicio = System.nanoTime();
        try {
            String metodo = ex.getRequestMethod();
            String caminho = ex.getRequestURI().getPath();
            if (metodo.equals("GET") && caminho.equals("/v1/estado")) {
                responder(ex, 200, Map.of("estado", "OK", "versao", VERSAO_API));
                return;
            }
            String banco = autenticar(ex);
            if (banco == null) { erro(ex, 401, "NAO_AUTORIZADO", "Credenciais em falta ou inválidas"); return; }

            switch (metodo + " " + caminho) {
                case "POST /v1/avaliacoes" -> avaliacao(ex, banco);
                case "POST /v1/decisoes-cliente" -> decisaoCliente(ex);
                case "POST /v1/contactos-oficiais" -> contactoOficial(ex, banco);
                case "POST /v1/verificacoes-contacto" -> verificacaoContacto(ex, banco);
                case "POST /v1/analises-mensagem" -> analiseMensagem(ex);
                case "POST /v1/denuncias" -> denuncia(ex, banco);
                case "POST /v1/contestacoes" -> contestacao(ex);
                case "GET /v1/alertas" -> alertas(ex);
                default -> {
                    if (metodo.equals("GET") && caminho.startsWith("/v1/denuncias/")) obterDenuncia(ex, caminho.substring(14));
                    else erro(ex, 404, "NAO_ENCONTRADO", "Caminho desconhecido: " + metodo + " " + caminho);
                }
            }
        } catch (PedidoInvalido e) {
            erro(ex, 400, "PEDIDO_INVALIDO", e.getMessage());
        } catch (IllegalArgumentException e) {
            erro(ex, 400, "PEDIDO_INVALIDO", e.getMessage());
        } catch (Exception e) {
            erro(ex, 500, "ERRO_INTERNO", "Erro interno");
        } finally {
            ex.close();
            long ms = (System.nanoTime() - inicio) / 1_000_000;
            if (ms > 300) System.err.println("Aviso: pedido demorou " + ms + " ms");
        }
    }

    private String autenticar(HttpExchange ex) {
        String a = ex.getRequestHeaders().getFirst("Authorization");
        if (a == null || !a.startsWith("Bearer ")) return null;
        return tokens.get(a.substring(7).trim());
    }

    // ---------- Endpoints ----------
    private void avaliacao(HttpExchange ex, String banco) throws IOException {
        String chave = ex.getRequestHeaders().getFirst("Idempotency-Key");
        if (chave == null || chave.isBlank() || chave.length() > 64)
            throw new PedidoInvalido("Cabeçalho Idempotency-Key obrigatório (até 64 caracteres)");
        String chaveCompleta = banco + "|" + chave;
        String anterior = idempotencia.get(chaveCompleta);
        if (anterior != null) { responderTexto(ex, 200, anterior); return; }

        Map<String, Object> p = corpo(ex);
        texto(p, "referencia_operacao");
        TipoOperacao tipo = enumeracao(TipoOperacao.class, texto(p, "tipo_operacao"), "tipo_operacao");
        texto(p, "canal");
        texto(obj(p, "ordenante"), "cliente_id");
        Map<String, Object> ben = obj(p, "beneficiario");
        texto(ben, "tipo_identificador");
        String hash = texto(ben, "identificador_hash");
        if (!HASH.matcher(hash).matches()) throw new PedidoInvalido("identificador_hash tem de ser HMAC-SHA256 em hexadecimal (64 caracteres)");
        boolean novo = bool(ben, "novo_para_cliente", null);
        Map<String, Object> mont = obj(p, "montante");
        FaixaMontante faixa = enumeracao(FaixaMontante.class, texto(mont, "faixa"), "montante.faixa");
        PercentagemSaldo pct = enumeracao(PercentagemSaldo.class, texto(mont, "percentagem_saldo"), "montante.percentagem_saldo");
        double multiplo = mont.get("multiplo_do_habitual") instanceof Number n ? n.doubleValue() : 1.0;
        Map<String, Object> d = obj(p, "contexto_dispositivo");
        boolean terceiro = bool(p, "autorizacao_pedida_por_terceiro", false);
        int hora = p.get("hora_local") instanceof String h
                ? OffsetDateTime.parse(h).getHour()
                : LocalTime.now(relogio).getHour();

        Operacao op = new Operacao(tipo, novo, rede.estado(hash), faixa, pct, multiplo,
                bool(d, "dispositivo_novo", null), bool(d, "primeira_operacao_apos_adesao", false),
                bool(d, "em_chamada", false), bool(d, "app_oficial", true), bool(d, "acesso_remoto_ativo", false),
                bool(d, "ecra_sobreposto", false), terceiro, rede.campanhaAtiva(), hora);
        Resultado r = motor.avaliar(op);

        String id = "av_" + seqAvaliacoes.incrementAndGet();
        avaliacoes.put(id, banco);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("avaliacao_id", id);
        resp.put("decisao", r.decisao());
        resp.put("pontuacao", r.pontuacao());
        List<Map<String, Object>> motivos = new ArrayList<>();
        for (var m : r.motivos()) {
            Map<String, Object> mm = new LinkedHashMap<>();
            mm.put("codigo", m.codigo());
            mm.put("pontos", m.pontos());
            motivos.add(mm);
        }
        resp.put("motivos", motivos);
        resp.put("regra_fixa_aplicada", r.regraFixaAplicada());
        resp.put("mensagem_cliente", r.mensagemCliente());
        resp.put("pausa_segundos", r.pausaSegundos());
        resp.put("versao_modelo", VERSAO_MODELO);
        String json = Json.stringify(resp);
        idempotencia.put(chaveCompleta, json);
        responderTexto(ex, 200, json);
    }

    private void decisaoCliente(HttpExchange ex) throws IOException {
        Map<String, Object> p = corpo(ex);
        String id = texto(p, "avaliacao_id");
        String escolha = texto(p, "escolha");
        if (!Set.of("CANCELOU", "CONTINUOU", "CONFIRMOU_NOUTRO_CANAL", "SEM_RESPOSTA").contains(escolha))
            throw new PedidoInvalido("escolha inválida");
        if (!avaliacoes.containsKey(id)) { erro(ex, 404, "NAO_ENCONTRADO", "Avaliação desconhecida"); return; }
        decisoesCliente.put(id, escolha);
        responderVazio(ex, 204);
    }

    private void contactoOficial(HttpExchange ex, String banco) throws IOException {
        Map<String, Object> p = corpo(ex);
        Map<String, Object> c = new HashMap<>();
        c.put("banco", banco);
        c.put("cliente_id", texto(p, "cliente_id"));
        c.put("canal", canalContacto(texto(p, "canal")));
        c.put("momento", OffsetDateTime.parse(texto(p, "momento")).toInstant());
        c.put("referencia", texto(p, "referencia"));
        contactos.add(c);
        responderVazio(ex, 201);
    }

    private void verificacaoContacto(HttpExchange ex, String banco) throws IOException {
        Map<String, Object> p = corpo(ex);
        String cliente = texto(p, "cliente_id");
        String canal = canalContacto(texto(p, "canal"));
        String ref = p.get("referencia_dita") instanceof String s ? s : null;
        Instant agora = relogio.instant();
        boolean encontrado;
        synchronized (contactos) {
            encontrado = contactos.stream().anyMatch(c -> banco.equals(c.get("banco")) && cliente.equals(c.get("cliente_id"))
                    && canal.equals(c.get("canal"))
                    && !((Instant) c.get("momento")).isBefore(agora.minus(JANELA_CONTACTO))
                    && !((Instant) c.get("momento")).isAfter(agora.plusSeconds(60))
                    && (ref == null || ref.equals(c.get("referencia"))));
        }
        responder(ex, 200, encontrado
                ? Map.of("resultado", "CONFIRMADO_OFICIAL",
                         "mensagem_cliente", "Sim, o seu banco contactou-o nos últimos 30 minutos por este canal.")
                : Map.of("resultado", "SEM_REGISTO",
                         "mensagem_cliente", "Não encontrámos nenhum contacto do seu banco. Desligue e ligue para o número oficial."));
    }

    private void analiseMensagem(HttpExchange ex) throws IOException {
        Map<String, Object> p = corpo(ex);
        String texto = texto(p, "texto");
        if (texto.length() > 2000) throw new PedidoInvalido("texto com mais de 2000 caracteres");
        ScannerMensagens.Resultado r = scanner.analisar(texto); // o texto não é guardado
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("risco", r.risco());
        resp.put("motivos", r.motivos());
        resp.put("mensagem_cliente", r.mensagemCliente());
        responder(ex, 200, resp);
    }

    private void denuncia(HttpExchange ex, String banco) throws IOException {
        Map<String, Object> p = corpo(ex);
        String tipoAlvo = texto(p, "tipo_alvo");
        String vetor = texto(p, "vetor");
        if (!Set.of("CHAMADA_FALSA", "SMS_WHATSAPP_LINK", "PAGINA_FALSA", "FALSA_ATUALIZACAO", "AUTORIZACAO_TERCEIRO",
                "COMERCIO", "TRANSFERENCIA_POR_ENGANO", "OUTRO").contains(vetor)) throw new PedidoInvalido("vetor inválido");
        String alvo = switch (tipoAlvo) {
            case "CONTA", "TELEMOVEL", "ALCUNHA_KWIK" -> {
                String h = texto(p, "alvo_hash");
                if (!HASH.matcher(h).matches()) throw new PedidoInvalido("alvo_hash tem de ser HMAC-SHA256 em hexadecimal");
                yield h;
            }
            case "LINK" -> texto(p, "dominio").toLowerCase(Locale.ROOT);
            case "APP" -> texto(p, "nome_app");
            default -> throw new PedidoInvalido("tipo_alvo inválido");
        };
        String origem = p.get("origem") instanceof String o ? o : "CLIENTE";
        if (!Set.of("CLIENTE", "EQUIPA_FRAUDE_BANCO").contains(origem)) throw new PedidoInvalido("origem inválida");
        String denunciante = p.get("denunciante_id") instanceof String s ? s : "anonimo-" + seq.incrementAndGet();
        RedeDenuncias.Denuncia d = rede.denunciar(banco, tipoAlvo, alvo, vetor, origem, denunciante,
                bool(p, "perdeu_dinheiro", false));
        responder(ex, 201, d.json());
    }

    private void obterDenuncia(HttpExchange ex, String id) throws IOException {
        var d = rede.obter(id);
        if (d.isEmpty()) { erro(ex, 404, "NAO_ENCONTRADO", "Denúncia desconhecida"); return; }
        responder(ex, 200, d.get().json());
    }

    private void contestacao(HttpExchange ex) throws IOException {
        Map<String, Object> p = corpo(ex);
        String id = texto(p, "denuncia_id");
        String motivo = texto(p, "motivo");
        if (motivo.length() > 500) throw new PedidoInvalido("motivo com mais de 500 caracteres");
        if (rede.obter(id).isEmpty()) { erro(ex, 404, "NAO_ENCONTRADO", "Denúncia desconhecida"); return; }
        responderVazio(ex, 202);
    }

    private void alertas(HttpExchange ex) throws IOException {
        Map<String, String> q = query(ex);
        Instant desde = q.containsKey("desde") ? OffsetDateTime.parse(q.get("desde")).toInstant() : null;
        List<Map<String, Object>> l = new ArrayList<>();
        for (var a : rede.alertas(desde, q.get("tipo"))) l.add(a.json());
        responder(ex, 200, Map.of("alertas", l));
    }

    // ---------- Auxiliares ----------
    static final class PedidoInvalido extends RuntimeException {
        PedidoInvalido(String m) { super(m); }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> corpo(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            String s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (s.isBlank()) throw new PedidoInvalido("Corpo do pedido vazio");
            Object o = Json.parse(s);
            if (!(o instanceof Map)) throw new PedidoInvalido("O corpo tem de ser um objeto JSON");
            return (Map<String, Object>) o;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Map<String, Object> p, String campo) {
        if (p.get(campo) instanceof Map<?, ?> m) return (Map<String, Object>) m;
        throw new PedidoInvalido("Campo obrigatório em falta ou inválido: " + campo);
    }

    private static String texto(Map<String, Object> p, String campo) {
        if (p.get(campo) instanceof String s && !s.isBlank()) return s;
        throw new PedidoInvalido("Campo obrigatório em falta ou inválido: " + campo);
    }

    private static boolean bool(Map<String, Object> p, String campo, Boolean omissao) {
        Object v = p.get(campo);
        if (v instanceof Boolean b) return b;
        if (v == null && omissao != null) return omissao;
        throw new PedidoInvalido("Campo obrigatório em falta ou inválido: " + campo);
    }

    private static <E extends Enum<E>> E enumeracao(Class<E> c, String v, String campo) {
        try { return Enum.valueOf(c, v); }
        catch (IllegalArgumentException e) { throw new PedidoInvalido("Valor inválido em " + campo + ": " + v); }
    }

    private static String canalContacto(String c) {
        if (!Set.of("CHAMADA", "SMS", "WHATSAPP", "EMAIL").contains(c)) throw new PedidoInvalido("canal inválido");
        return c;
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return m;
        for (String par : q.split("&")) {
            String[] kv = par.split("=", 2);
            if (kv.length == 2) m.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8), URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return m;
    }

    private static void responder(HttpExchange ex, int codigo, Object corpo) throws IOException {
        responderTexto(ex, codigo, Json.stringify(corpo));
    }

    private static void responderTexto(HttpExchange ex, int codigo, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(codigo, b.length);
        try (OutputStream o = ex.getResponseBody()) { o.write(b); }
    }

    private static void responderVazio(HttpExchange ex, int codigo) throws IOException {
        ex.sendResponseHeaders(codigo, -1);
    }

    private static void erro(HttpExchange ex, int codigo, String cod, String msg) throws IOException {
        responder(ex, codigo, Map.of("codigo", cod, "mensagem", msg));
    }
}
