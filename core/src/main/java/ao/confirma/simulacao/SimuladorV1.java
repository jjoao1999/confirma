package ao.confirma.simulacao;

import ao.confirma.engine.Assessment;
import ao.confirma.engine.Assessment.Recommendation;
import ao.confirma.engine.RiskEngine;
import ao.confirma.engine.Signals;
import ao.confirma.engine.Signals.RecipientStatus;
import ao.confirma.engine.Signals.TransactionType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Simulação Kianda Bank (FICTÍCIO) para o motor v1.0.
 * 5.000 operações legítimas, 180 burlas (mesma mistura da v0.3) e 600 operações legítimas
 * ATÍPICAS (lista de falsos positivos da Risk Engine Specification v1.0, §15).
 * Probabilidades = hipóteses escritas à mão a partir dos relatos da Descoberta; não são dados reais.
 * ~10% dos clientes não têm o SDK: os sinais do telemóvel ficam DESCONHECIDOS (null).
 */
public final class SimuladorV1 {

    record Caso(String grupo, String tipo, boolean burla, Assessment a) { }

    final Random rnd;
    final Random rndStand;
    final RiskEngine engine = new RiskEngine();
    int seq = 0;

    SimuladorV1(long semente) { rnd = new Random(semente); rndStand = new Random(semente * 31 + 7); }

    public static void main(String[] args) throws IOException {
        long semente = args.length > 0 ? Long.parseLong(args[0]) : 2026L;
        Path saida = Path.of(args.length > 1 ? args[1] : "resultados/v1.0-semente-" + semente);
        Files.createDirectories(saida);
        SimuladorV1 sim = new SimuladorV1(semente);
        String rel = sim.relatorio(sim.correr(), semente);
        System.out.print(rel);
        Files.writeString(saida.resolve("resumo.txt"), rel);
    }

    List<Caso> correr() {
        List<Caso> l = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) l.add(caso("Legítima", "Normal", false, legitima()));
        String[] fp = {"Comerciante com muitos clientes", "Compra de viatura", "Novo telemóvel",
                "Pagamento de salários", "Nova conta (sem histórico)", "Campanha comercial"};
        for (String g : fp) for (int i = 0; i < 100; i++) l.add(caso("Legítima atípica", g, false, atipica(g)));
        Map<String, Integer> mix = new LinkedHashMap<>();
        mix.put("Falsa atualização do MCX Express", 40);
        mix.put("Chamada falsa do banco/EMIS", 45);
        mix.put("SMS/WhatsApp com link ou página falsa", 30);
        mix.put("Operações por autorizar", 25);
        mix.put("Comércio / pagamento antecipado", 25);
        mix.put("Transferência 'por engano'", 15);
        for (var e : mix.entrySet()) for (int i = 0; i < e.getValue(); i++) l.add(caso("Burla", e.getKey(), true, burla(e.getKey())));
        return l;
    }

    Caso caso(String grupo, String tipo, boolean burla, Signals s) { return new Caso(grupo, tipo, burla, engine.evaluate(s)); }

    // ---------- geradores ----------
    Signals.Builder comum(double habitual, double mult) {
        boolean sdk = !p(0.10);
        return Signals.builder("KB-" + (++seq)).amount(habitual * mult).habitualAmount(habitual)
                .inCall(sdk ? false : null).remoteAccess(sdk ? false : null).screenOverlay(sdk ? false : null)
                .sideloadedApp(sdk ? false : null).newDeviceOrCredentials(false).atypicalFrequency(false)
                .knownRecipient(true).recipientStatus(RecipientStatus.NO_KNOWN_INDICATORS).corroboratedReports(0)
                .nearlyEmptiesAccount(false).atypicalHour(false).receivingSpike(false).merchantProfile(false);
    }

    double habitual() { return 5_000 + rnd.nextDouble() * 195_000; }
    double mult(double pAlto) { return p(pAlto) ? 3 + rnd.nextDouble() * 7 : 0.2 + rnd.nextDouble() * 2.3; }
    boolean p(double x) { return rnd.nextDouble() < x; }

    Signals legitima() {
        Signals.Builder b = comum(habitual(), mult(0.06));
        Signals tmp = b.build();
        boolean sdk = tmp.inCall() != null;
        boolean pedido = p(0.08);
        if (pedido) b.type(TransactionType.PAYMENT_REQUEST).requestedByThirdParty(true);
        b.knownRecipient(!p(pedido ? 0.40 : 0.25));
        b.newDeviceOrCredentials(p(0.02)).atypicalFrequency(p(0.03)).nearlyEmptiesAccount(p(0.05)).atypicalHour(p(0.04));
        if (sdk) b.inCall(p(0.08)).remoteAccess(p(0.003)).screenOverlay(p(0.01)).sideloadedApp(p(0.01));
        double r = rnd.nextDouble();
        if (r < 0.006) b.recipientStatus(RecipientStatus.FLAGGED).corroboratedReports(1);
        else if (r < 0.007) b.recipientStatus(RecipientStatus.UNDER_INVESTIGATION).corroboratedReports(2);
        return b.build();
    }

    Signals atipica(String g) {
        double h = habitual();
        return switch (g) {
            case "Comerciante com muitos clientes" -> comum(h, mult(0.05)).knownRecipient(false)
                    .receivingSpike(true).merchantProfile(true).inCall(p(0.15)).build();
            case "Compra de viatura" -> comum(h, 15 + rnd.nextDouble() * 15).knownRecipient(false)
                    .nearlyEmptiesAccount(p(0.50)).inCall(p(0.30)).merchantProfile(rndStand.nextDouble() < 0.70).build();   // 70% a stands conhecidos (gerador à parte: não altera os outros dados)
            case "Novo telemóvel" -> comum(h, mult(0.10)).newDeviceOrCredentials(true).knownRecipient(!p(0.40)).build();
            case "Pagamento de salários" -> comum(h, mult(0.30)).atypicalFrequency(true).knownRecipient(!p(0.20)).build();
            case "Nova conta (sem histórico)" -> comum(h, 1).habitualAmount(null).knownRecipient(false)
                    .newDeviceOrCredentials(p(0.30)).build();
            case "Campanha comercial" -> comum(h, mult(0.05)).knownRecipient(false).receivingSpike(true).build();
            default -> throw new IllegalArgumentException(g);
        };
    }

    Signals burla(String t) {
        Signals.Builder b = comum(habitual(), 1);
        boolean sdk = b.build().inCall() != null;
        b.knownRecipient(!p(0.90));
        rede(b, 0.25, 0.10, 0.10);
        switch (t) {
            case "Falsa atualização do MCX Express" -> {
                b.amount(b.build().habitualAmount() * mult(0.75)).newDeviceOrCredentials(p(0.20))
                        .nearlyEmptiesAccount(p(0.75)).atypicalHour(p(0.40));
                if (sdk) b.remoteAccess(p(0.55)).screenOverlay(p(0.40)).sideloadedApp(p(0.70));
            }
            case "Chamada falsa do banco/EMIS" -> {
                b.amount(b.build().habitualAmount() * mult(0.70)).nearlyEmptiesAccount(p(0.50));
                if (sdk) b.inCall(p(0.70));
            }
            case "SMS/WhatsApp com link ou página falsa" -> {
                b.amount(b.build().habitualAmount() * mult(0.60)).newDeviceOrCredentials(p(0.85))
                        .nearlyEmptiesAccount(p(0.70)).atypicalHour(p(0.35)).knownRecipient(!p(0.95));
            }
            case "Operações por autorizar" -> {
                b.type(TransactionType.PAYMENT_REQUEST).requestedByThirdParty(p(0.95)).knownRecipient(!p(0.80))
                        .amount(b.build().habitualAmount() * mult(0.30));
                if (sdk) b.inCall(p(0.60));
            }
            case "Comércio / pagamento antecipado" -> {
                b.amount(b.build().habitualAmount() * mult(0.35)).receivingSpike(p(0.40)).nearlyEmptiesAccount(p(0.15));
                rede(b, 0.35, 0.15, 0.05);
                if (sdk) b.inCall(p(0.10));
            }
            case "Transferência 'por engano'" -> {
                b.amount(b.build().habitualAmount() * mult(0.40));
                if (sdk) b.inCall(p(0.65));
            }
            default -> throw new IllegalArgumentException(t);
        }
        return b.build();
    }

    /** Estado do destinatário na rede: denúncias corroboradas, em investigação, incidente confirmado. */
    void rede(Signals.Builder b, double corrob, double invest, double confirm) {
        double r = rnd.nextDouble();
        if (r < confirm) b.recipientStatus(RecipientStatus.CONFIRMED_INCIDENT).corroboratedReports(3);
        else if (r < confirm + invest) b.recipientStatus(RecipientStatus.UNDER_INVESTIGATION).corroboratedReports(2);
        else if (r < confirm + invest + corrob) b.recipientStatus(RecipientStatus.FLAGGED).corroboratedReports(2);
    }

    // ---------- relatório ----------
    String relatorio(List<Caso> casos, long semente) {
        StringBuilder sb = new StringBuilder();
        sb.append("SIMULAÇÃO KIANDA BANK (fictício) — motor v1.0 (").append(RiskEngine.POLICY_VERSION)
          .append("), semente ").append(semente).append(" — ambiente simulado\n\n");
        List<Caso> burlas = casos.stream().filter(Caso::burla).toList();
        List<Caso> legit = casos.stream().filter(c -> c.grupo().equals("Legítima")).toList();
        linha(sb, "Burlas", burlas);
        linha(sb, "Legítimas normais", legit);
        linha(sb, "Legítimas atípicas", casos.stream().filter(c -> c.grupo().equals("Legítima atípica")).toList());
        sb.append("\nPor grupo:\n");
        Map<String, List<Caso>> por = new LinkedHashMap<>();
        for (Caso c : casos) if (!c.grupo().equals("Legítima")) por.computeIfAbsent(c.grupo() + " | " + c.tipo(), k -> new ArrayList<>()).add(c);
        por.forEach((k, v) -> linha(sb, "  " + k, v));
        long comp = burlas.stream().filter(c -> "DEVICE_COMPROMISED_REVIEW".equals(c.a().precedenceRule())).count();
        long compL = legit.stream().filter(c -> "DEVICE_COMPROMISED_REVIEW".equals(c.a().precedenceRule())).count();
        sb.append(String.format("%nRegra P0 (telemóvel comprometido -> REVIEW): %d burlas, %d legítimas normais%n", comp, compL));
        return sb.toString();
    }

    static void linha(StringBuilder sb, String nome, List<Caso> l) {
        int n = l.size();
        long w = l.stream().filter(c -> c.a().recommendation().atLeast(Recommendation.WARN)).count();
        long r = l.stream().filter(c -> c.a().recommendation() == Recommendation.REVIEW).count();
        long u = l.stream().filter(c -> c.a().recommendation() == Recommendation.UNDETERMINED).count();
        sb.append(String.format(Locale.ROOT, "%-62s n=%5d | WARN ou mais %5.1f%% | REVIEW %5.1f%% | UNDETERMINED %4.1f%%%n",
                nome, n, 100.0 * w / n, 100.0 * r / n, 100.0 * u / n));
    }
}
