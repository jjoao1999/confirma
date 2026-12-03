package ao.confirma.retro;

import ao.confirma.api.Json;
import ao.confirma.apiv1.ConfirmaApiV1;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;

/**
 * Avaliação retrospetiva: pega numa exportação histórica do banco (transações + denúncias que chegaram depois)
 * e reproduz tudo por ordem cronológica no núcleo da API, como se o Confirma já estivesse ligado.
 *
 * Regras de honestidade:
 *  - o motor só "sabe" o que já tinha acontecido até ao instante de cada operação (as denúncias entram na hora em que chegaram);
 *  - os rótulos (label, fraud_type) servem só para medir, nunca entram no pedido;
 *  - todas as operações são comunicadas como EXECUTED, porque no passado foram mesmo executadas.
 */
public final class AvaliacaoRetrospetiva {

    /** Relógio que avança com a reprodução, para que denúncias e campanhas usem a hora histórica. */
    static final class RelogioMovel extends Clock {
        Instant agora;
        RelogioMovel(Instant i) { agora = i; }
        public ZoneId getZone() { return ZoneOffset.ofHours(1); }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return agora; }
    }

    public record Resultado(String txId, String sender, String recipient, double amount, String label, String fraudType,
                            String recommendation, int score, List<String> factors, long latencyMs, int victimIndex) { }

    public static final String TOKEN = "Bearer retro-kianda";
    final List<Resultado> resultados = new ArrayList<>();
    int aquecidas = 0, contasParaAnalista = 0;
    /** Operações antes deste instante alimentam o histórico mas não entram nas métricas (arranque a frio). */
    Instant inicioMedicao;

    public static void main(String[] a) throws IOException {
        Path dir = Path.of(a.length > 0 ? a[0] : "dados/exportacao-2026");
        Path out = Path.of(a.length > 1 ? a[1] : "resultados/retrospetiva-" + dir.getFileName());
        AvaliacaoRetrospetiva r = new AvaliacaoRetrospetiva().correr(dir);
        Files.createDirectories(out);
        Files.writeString(out.resolve("relatorio.md"), r.relatorio(dir.toString()));
        Files.write(out.resolve("avaliacoes.csv"), r.csv());
        System.out.println(r.relatorio(dir.toString()));
        System.out.println("Escrito em " + out);
    }

    public AvaliacaoRetrospetiva correr(Path dir) throws IOException {
        List<String[]> tx = ler(dir.resolve("transacoes.csv"));
        List<String[]> den = ler(dir.resolve("denuncias.csv"));
        // eventos por ordem cronológica (denúncia e transação no mesmo instante: a transação primeiro)
        record Ev(Instant t, int ordem, String[] l) { }
        List<Ev> evs = new ArrayList<>();
        for (String[] l : tx) evs.add(new Ev(Instant.parse(l[1]), 0, l));
        // Cenário "e se": denúncias a chegar X minutos depois da operação (ex.: botão Denunciar na app), em vez da hora real.
        Integer atraso = Integer.getInteger("confirma.atrasoDenunciaMin");
        Map<String, Instant> horaTx = new HashMap<>();
        for (String[] l : tx) horaTx.put(l[0], Instant.parse(l[1]));
        // Cenário "botão Denunciar": uma fração das denúncias (escolha determinística por denúncia) entra pela app,
        // 15 minutos depois da operação; as restantes chegam pelo canal e hora reais.
        double adocao = Double.parseDouble(System.getProperty("confirma.adocaoApp", "0"));
        Set<String> viaApp = new HashSet<>();
        Random sorteio = new Random(2026);   // mesma escolha em todas as corridas com o mesmo ficheiro
        for (String[] l : den) {
            boolean app = sorteio.nextDouble() < adocao;
            if (app) viaApp.add(l[0]);
            Instant t = app ? horaTx.get(l[2]).plus(Duration.ofMinutes(15))
                    : atraso == null ? Instant.parse(l[1]) : horaTx.get(l[2]).plus(Duration.ofMinutes(atraso));
            evs.add(new Ev(t, 1, l));
        }
        Map<String, String> avaliacaoDaTx = new HashMap<>();
        evs.sort(Comparator.comparing(Ev::t).thenComparingInt(Ev::ordem));

        int diasAquecimento = Integer.getInteger("confirma.aquecimentoDias", ExportacaoKianda.AQUECIMENTO);
        if (!evs.isEmpty()) inicioMedicao = evs.get(0).t().truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(Duration.ofDays(diasAquecimento));
        RelogioMovel clock = new RelogioMovel(evs.isEmpty() ? Instant.now() : evs.get(0).t());
        // credencial de lote: o histórico entra a milhares de pedidos por minuto, sem o limite de produção
        Map<String, ConfirmaApiV1.Client> clientes = new HashMap<>(ConfirmaApiV1.sandboxClients());
        clientes.put("retro-kianda", new ConfirmaApiV1.Client("KIANDA_BANK", clientes.get("sandbox-kianda").scopes(), Integer.MAX_VALUE, false));
        ConfirmaApiV1 api = new ConfirmaApiV1(clientes, clock);
        // política candidata (ex.: -Dconfirma.pesoDenunciaApp=10 liga o fator LINKED_APP_REPORT)
        int pesoApp = Integer.getInteger("confirma.pesoDenunciaApp", 0);
        if (pesoApp > 0) api.usePolicyForReplay("KIANDA_BANK", new ao.confirma.engine.Policy("1.1-candidata", 30, 60, null, null,
                Map.of("LINKED_APP_REPORT", pesoApp)));
        // contas de comerciantes registadas (no banco real: lista do onboarding de comerciantes)
        for (String[] l : tx) if (l[3].startsWith("ACC-M") && !l[3].startsWith("ACC-MULA")) api.registerMerchant("KIANDA_BANK", l[3]);

        Map<String, Integer> vitimasPorConta = new HashMap<>();
        int ev = 0;
        for (Ev e : evs) {
            clock.agora = e.t();
            String[] l = e.l();
            if (e.ordem() == 1 && viaApp.contains(l[0])) {
                MemExchange x = chamar(api, "POST", "/v1/fraud/reports/in-app",
                        Map.of("assessment_id", avaliacaoDaTx.get(l[2]), "fraud_type", l[4]), "app-" + l[0]);
                if (x.status >= 300) throw new IllegalStateException("denúncia na app " + l[0] + " -> " + x.status + " " + x.response);
                continue;
            }
            if (e.ordem() == 1) {
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("external_report_id", l[0]); b.put("transaction_id", l[2]); b.put("reported_account_id", l[3]);
                b.put("fraud_type", l[4]); b.put("source", "CUSTOMER_CALL");
                chamar(api, "POST", "/v1/fraud/reports", b, "rep-" + l[0]);
                continue;
            }
            Map<String, Object> dev = new LinkedHashMap<>();
            putBool(dev, "in_call", l[10]); putBool(dev, "remote_access", l[11]);
            putBool(dev, "screen_overlay", l[12]); putBool(dev, "sideloaded_app", l[13]);
            Map<String, Object> ctx = new LinkedHashMap<>();
            ctx.put("device_reference", l[9]);
            if (!l[8].isEmpty()) ctx.put("balance_ratio", Double.parseDouble(l[8]));
            if (!dev.isEmpty()) ctx.put("device_signals", dev);
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("transaction_id", l[0]); b.put("transaction_revision", 1); b.put("sender_id", l[2]); b.put("recipient_id", l[3]);
            b.put("amount", Double.parseDouble(l[4])); b.put("currency", "AOA"); b.put("transaction_type", l[5]);
            b.put("initiation_type", l[6]); b.put("channel", l[7]); b.put("timestamp", l[1]); b.put("context", ctx);
            MemExchange r = chamar(api, "POST", "/v1/risk/evaluate", b, "ev-" + l[0]);
            if (r.status != 200) throw new IllegalStateException(l[0] + " -> " + r.status + " " + r.response);
            @SuppressWarnings("unchecked") Map<String, Object> o = (Map<String, Object>) Json.parse(r.response);
            avaliacaoDaTx.put(l[0], (String) o.get("assessment_id"));
            int vi = "FRAUD".equals(l[14]) ? vitimasPorConta.merge(l[3], 1, Integer::sum) : 0;
            @SuppressWarnings("unchecked") List<String> f = (List<String>) o.get("risk_factors");
            if (e.t().isBefore(inicioMedicao)) aquecidas++; else resultados.add(new Resultado(l[0], l[2], l[3], Double.parseDouble(l[4]), l[14], l[15], (String) o.get("recommendation"),
                    ((Number) o.get("risk_score")).intValue(), f, ((Number) o.get("processing_time_ms")).longValue(), vi));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("transaction_id", l[0]); out.put("assessment_id", o.get("assessment_id")); out.put("bank_decision", "APPROVE");
            out.put("transaction_status", "EXECUTED"); out.put("event_id", "OUT-" + l[0]); out.put("timestamp", l[1]);
            chamar(api, "POST", "/v1/transactions/outcomes", out, "out-" + l[0]);
            ev++;
        }
        // Contas estabelecidas com denúncias, enviadas ao analista (o modo sombra não cria alertas de transação, só estes)
        MemExchange al = new MemExchange("GET", "/v1/alerts?limit=100", null, "Authorization", TOKEN);
        api.handle(al);
        contasParaAnalista = (int) ((List<?>) ((Map<?, ?>) Json.parse(al.response)).get("data")).stream()
                .filter(x -> "REPORTS_ON_ESTABLISHED_ACCOUNT".equals(((Map<?, ?>) x).get("alert_type"))).count();
        api.stop();
        return this;
    }

    static void putBool(Map<String, Object> m, String k, String v) { if (!v.isEmpty()) m.put(k, Boolean.parseBoolean(v)); }

    static MemExchange chamar(ConfirmaApiV1 api, String m, String path, Map<String, Object> body, String idem) throws IOException {
        MemExchange x = new MemExchange(m, path, Json.stringify(body), "Authorization", TOKEN, "Idempotency-Key", idem, "X-Confirma-Mode", "SHADOW",
                "Content-Type", "application/json");
        api.handle(x);
        return x;
    }

    static List<String[]> ler(Path p) throws IOException {
        List<String> ls = Files.readAllLines(p);
        List<String[]> out = new ArrayList<>();
        for (int i = 1; i < ls.size(); i++) if (!ls.get(i).isBlank()) out.add(ls.get(i).split(",", -1));
        return out;
    }

    // ===================================== métricas =====================================
    static boolean warnMais(Resultado r) { return !r.recommendation().equals("ALLOW") && !r.recommendation().equals("UNDETERMINED"); }
    static boolean review(Resultado r) { return r.recommendation().equals("REVIEW"); }
    static String pct(long a, long b) { return b == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * a / b); }

    public Map<String, Object> metricas() {
        List<Resultado> fr = resultados.stream().filter(r -> r.label().equals("FRAUD")).toList();
        List<Resultado> lg = resultados.stream().filter(r -> r.label().equals("LEGITIMATE")).toList();
        long frW = fr.stream().filter(AvaliacaoRetrospetiva::warnMais).count(), frR = fr.stream().filter(AvaliacaoRetrospetiva::review).count();
        long lgW = lg.stream().filter(AvaliacaoRetrospetiva::warnMais).count(), lgR = lg.stream().filter(AvaliacaoRetrospetiva::review).count();
        double valFr = fr.stream().mapToDouble(Resultado::amount).sum(), valR = fr.stream().filter(AvaliacaoRetrospetiva::review).mapToDouble(Resultado::amount).sum();
        long[] lat = resultados.stream().mapToLong(Resultado::latencyMs).sorted().toArray();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("transacoes", resultados.size()); m.put("burlas", fr.size()); m.put("legitimas", lg.size());
        m.put("deteccao_warn_mais", frW); m.put("deteccao_review", frR);
        m.put("falsos_alarmes_warn_mais", lgW); m.put("falsos_alarmes_review", lgR);
        m.put("precisao_review", frR + lgR == 0 ? 0 : (double) frR / (frR + lgR));
        m.put("valor_burlas", valFr); m.put("valor_em_review", valR);
        m.put("latencia_p50", lat.length == 0 ? 0 : lat[lat.length / 2]); m.put("latencia_p95", lat.length == 0 ? 0 : lat[(int) (lat.length * 0.95)]);
        return m;
    }

    public String relatorio(String fonte) {
        Map<String, Object> m = metricas();
        List<Resultado> fr = resultados.stream().filter(r -> r.label().equals("FRAUD")).toList();
        long nf = fr.size(), nl = (int) m.get("legitimas");
        long frW = (long) m.get("deteccao_warn_mais"), frR = (long) m.get("deteccao_review");
        long lgW = (long) m.get("falsos_alarmes_warn_mais"), lgR = (long) m.get("falsos_alarmes_review");
        StringBuilder s = new StringBuilder();
        s.append("# Avaliação retrospetiva — Kianda Bank (fictício), em ambiente simulado\n\n");
        s.append("Fonte: `").append(fonte).append("` · motor v1.0 (política 1.0-sandbox) · ").append(m.get("transacoes")).append(" operações medidas, depois de ").append(aquecidas).append(" operações de aquecimento (histórico).\n\n");
        s.append("| Indicador | Valor |\n|---|---|\n");
        s.append("| Burlas com aviso ou revisão (≥WARN) | ").append(frW).append("/").append(nf).append(" (").append(pct(frW, nf)).append(") |\n");
        s.append("| Burlas em revisão (REVIEW) | ").append(frR).append("/").append(nf).append(" (").append(pct(frR, nf)).append(") |\n");
        s.append("| Precisão da revisão (REVIEW que era burla) | ").append(pct(frR, frR + lgR)).append(" |\n");
        s.append("| Fricção: legítimas com aviso (≥WARN) | ").append(lgW).append("/").append(nl).append(" (").append(pct(lgW, nl)).append(") |\n");
        long porDenuncia = resultados.stream().filter(r -> r.label().equals("LEGITIMATE") && warnMais(r)
                && (r.factors().contains("LINKED_APP_REPORT") || r.factors().contains("CORROBORATED_FRAUD_REPORTS"))).count();
        s.append("| Legítimas avisadas por causa de uma denúncia | ").append(porDenuncia).append(" |\n");
        s.append("| Contas estabelecidas com denúncias, enviadas ao analista | ").append(contasParaAnalista).append(" |\n");
        s.append("| Legítimas em revisão | ").append(lgR).append(" (").append(pct(lgR, nl)).append(") |\n");
        s.append(String.format(Locale.ROOT, "| Valor das burlas que teria ido a revisão | %s de %s Kz |%n", kz((double) m.get("valor_em_review")), kz((double) m.get("valor_burlas"))));
        s.append("| Latência do motor p50 / p95 (em memória) | ").append(ms(m.get("latencia_p50"))).append(" / ").append(ms(m.get("latencia_p95"))).append(" |\n\n");

        s.append("## Por tipo de burla\n\n| Tipo | Operações | ≥WARN | REVIEW |\n|---|---|---|---|\n");
        new TreeMap<>(groupBy(fr, Resultado::fraudType)).forEach((k, v) -> {
            long w = v.stream().filter(AvaliacaoRetrospetiva::warnMais).count(), r = v.stream().filter(AvaliacaoRetrospetiva::review).count();
            s.append("| ").append(k).append(" | ").append(v.size()).append(" | ").append(pct(w, v.size())).append(" | ").append(pct(r, v.size())).append(" |\n");
        });

        s.append("\n## Por tipo de conta recetora\n\n| Conta | Operações | ≥WARN | REVIEW |\n|---|---|---|---|\n");
        Map<String, List<Resultado>> porConta = new LinkedHashMap<>();
        for (Resultado r : resultados) {
            String k = r.recipient().startsWith("ACC-MULA") ? "Conta-mula nova (burla)" : r.recipient().startsWith("ACC-ANTIGA") ? "Conta-mula antiga, reativada (burla)"
                    : r.recipient().startsWith("ACC-SAZONAL") ? "Vendedor sazonal reativado (legítima)" : null;
            if (k != null) porConta.computeIfAbsent(k, x -> new ArrayList<>()).add(r);
        }
        porConta.forEach((k, v) -> {
            long w = v.stream().filter(AvaliacaoRetrospetiva::warnMais).count(), r = v.stream().filter(AvaliacaoRetrospetiva::review).count();
            s.append("| ").append(k).append(" | ").append(v.size()).append(" | ").append(pct(w, v.size())).append(" | ").append(pct(r, v.size())).append(" |\n");
        });

        s.append("\n## Efeito de rede: deteção por ordem da vítima na mesma conta-mula\n\n| Vítima nº | Operações | ≥WARN | REVIEW |\n|---|---|---|---|\n");
        new TreeMap<>(groupBy(fr, r -> r.victimIndex() >= 4 ? "4+" : String.valueOf(r.victimIndex()))).forEach((k, v) -> {
            long w = v.stream().filter(AvaliacaoRetrospetiva::warnMais).count(), r = v.stream().filter(AvaliacaoRetrospetiva::review).count();
            s.append("| ").append(k).append(" | ").append(v.size()).append(" | ").append(pct(w, v.size())).append(" | ").append(pct(r, v.size())).append(" |\n");
        });

        s.append("\n## Fatores mais frequentes\n\n| Fator | Em burlas | Em legítimas |\n|---|---|---|\n");
        Map<String, long[]> fc = new TreeMap<>();
        for (Resultado r : resultados) for (String f : r.factors()) fc.computeIfAbsent(f, k -> new long[2])[r.label().equals("FRAUD") ? 0 : 1]++;
        fc.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0] + y.getValue()[1], x.getValue()[0] + x.getValue()[1]))
                .forEach(e -> s.append("| ").append(e.getKey()).append(" | ").append(e.getValue()[0]).append(" | ").append(e.getValue()[1]).append(" |\n"));
        s.append("\nNota: dados sintéticos, gerados para testar o método. Os números medem o pipeline, não o mundo real; ");
        s.append("com uma exportação real pseudonimizada, o mesmo comando dá a primeira medição honesta.\n");
        return s.toString();
    }

    static <K> Map<K, List<Resultado>> groupBy(List<Resultado> l, java.util.function.Function<Resultado, K> f) {
        Map<K, List<Resultado>> m = new LinkedHashMap<>();
        for (Resultado r : l) m.computeIfAbsent(f.apply(r), k -> new ArrayList<>()).add(r);
        return m;
    }

    static String ms(Object v) { long x = ((Number) v).longValue(); return x < 1 ? "<1 ms" : x + " ms"; }

    static String kz(double v) {
        String s = String.format(Locale.ROOT, "%,.0f", v);
        return s.replace(',', '.');
    }

    List<String> csv() {
        List<String> o = new ArrayList<>();
        o.add("transaction_id,label,fraud_type,victim_index,recommendation,risk_score,factors,latency_ms");
        for (Resultado r : resultados) o.add(String.join(",", r.txId(), r.label(), r.fraudType(), String.valueOf(r.victimIndex()),
                r.recommendation(), String.valueOf(r.score()), String.join("|", r.factors()), String.valueOf(r.latencyMs())));
        return o;
    }
}
