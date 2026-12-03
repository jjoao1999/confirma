package ao.confirma.retro;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Gera uma exportação bancária SINTÉTICA do Kianda Bank (fictício): 45 dias de operações (15 de aquecimento + 30 medidos) e as denúncias que
 * chegaram depois. É o formato que se pediria a um banco real (pseudonimizado) para a avaliação retrospetiva.
 *
 * Diferença para a simulação v1.0: aqui o histórico, os destinatários conhecidos, os picos de receção e as
 * denúncias NÃO vêm prontos: o núcleo da API calcula-os a partir das operações, como faria em produção.
 * Só os sinais do telemóvel (SDK) vêm na linha, como viriam do banco.
 */
public final class ExportacaoKianda {

    record Cliente(String id, double habitual, List<String> regulares, boolean temSdk, String dispositivo) { }

    public static final String CABECALHO_TX = "transaction_id,timestamp,sender_id,recipient_id,amount,transaction_type,initiation_type,channel,balance_ratio,device_reference,in_call,remote_access,screen_overlay,sideloaded_app,label,fraud_type";
    public static final String CABECALHO_DEN = "report_id,reported_at,transaction_id,reported_account_id,fraud_type";

    /** 45 dias: os primeiros 15 só servem para o Confirma aprender o histórico (como um banco real enviaria 90 dias). */
    public static final int DIAS = 45, AQUECIMENTO = 15;
    /** Denúncias sobre operações legítimas no período medido (cerca de 1 por cada 2 burlas reais). */
    public static final int FALSAS = 40;
    /** v1.6: contas antigas (6 contas-mula alugadas e 6 vendedores sazonais legítimos). */
    public static final int ANTIGAS = 6;
    final Random rnd;
    final Instant inicio = Instant.parse("2026-10-01T06:00:00Z");
    final List<String> tx = new ArrayList<>();
    final List<String> den = new ArrayList<>();
    int seqTx = 0, seqDen = 0;

    ExportacaoKianda(long semente) { rnd = new Random(semente); }

    public static void main(String[] a) throws IOException {
        long semente = a.length > 0 ? Long.parseLong(a[0]) : 2026L;
        Path dir = Path.of(a.length > 1 ? a[1] : "dados/exportacao-" + semente);
        new ExportacaoKianda(semente).gerar().escrever(dir);
        System.out.println("Exportação sintética escrita em " + dir);
    }

    boolean p(double x) { return rnd.nextDouble() < x; }

    ExportacaoKianda gerar() {
        List<String> comerciantes = new ArrayList<>();
        for (int i = 1; i <= 20; i++) comerciantes.add(String.format("ACC-M%02d", i));
        List<Cliente> clientes = new ArrayList<>();
        for (int i = 1; i <= 400; i++) {
            List<String> reg = new ArrayList<>();
            int n = 3 + rnd.nextInt(4);
            for (int k = 0; k < n; k++) reg.add(p(0.4) ? comerciantes.get(rnd.nextInt(20)) : String.format("ACC-C%04d", 1 + rnd.nextInt(400)));
            clientes.add(new Cliente(String.format("ACC-C%04d", i), 5_000 + rnd.nextDouble() * 145_000, reg, !p(0.10), String.format("DEV-C%04d", i)));
        }
        // ---- 45 dias de operações (15 de aquecimento + 30 medidos) legítimas ----
        for (int dia = 0; dia < DIAS; dia++) {
            for (Cliente c : clientes) {
                if (!p(0.45)) continue;
                Instant t = inicio.plus(Duration.ofDays(dia)).plus(Duration.ofMinutes(rnd.nextInt(16 * 60)));
                double r = rnd.nextDouble();
                String dest; double v; String tipo = "TRANSFER", ini = "CUSTOMER_INITIATED"; Double ratio = null;
                if (r < 0.78) { dest = c.regulares().get(rnd.nextInt(c.regulares().size())); v = c.habitual() * (0.4 + rnd.nextDouble() * 1.3); }
                else if (r < 0.93) { dest = String.format("ACC-C%04d", 1 + rnd.nextInt(400)); v = c.habitual() * (0.3 + rnd.nextDouble() * 1.5); }
                else if (r < 0.98) { dest = comerciantes.get(rnd.nextInt(20)); v = c.habitual() * (0.2 + rnd.nextDouble()); tipo = "PAYMENT_REQUEST"; ini = "THIRD_PARTY_REQUEST"; }
                else { dest = "ACC-M01"; v = c.habitual() * (12 + rnd.nextDouble() * 15); ratio = 0.6 + rnd.nextDouble() * 0.35; }   // compra grande num stand
                if (ratio == null && p(0.04)) ratio = 0.8 + rnd.nextDouble() * 0.2;
                String disp = p(0.005) ? c.dispositivo() + "-NOVO" : c.dispositivo();
                linha(t, c, dest, v, tipo, ini, ratio, disp, p(0.06), p(0.002), p(0.008), p(0.008), "LEGITIMATE", "");
            }
        }
        // ---- burlas: 10 contas-mula, cada uma ativa um dia, com 3 a 8 vítimas ----
        String[] tipos = {"FAKE_APP_UPDATE", "SOCIAL_ENGINEERING", "PAYMENT_REQUEST_SCAM", "COMMERCE_SCAM", "FAKE_APP_UPDATE",
                "SOCIAL_ENGINEERING", "PHISHING", "SOCIAL_ENGINEERING", "COMMERCE_SCAM", "FAKE_APP_UPDATE",
                "PAYMENT_REQUEST_SCAM", "SOCIAL_ENGINEERING", "FAKE_APP_UPDATE", "PHISHING", "SOCIAL_ENGINEERING", "COMMERCE_SCAM"};
        for (int m = 0; m < 16; m++) {
            String mula = String.format("ACC-MULA%02d", m + 1);
            Instant dia = inicio.plus(Duration.ofDays(AQUECIMENTO + rnd.nextInt(DIAS - AQUECIMENTO - 2))).plus(Duration.ofHours(1 + rnd.nextInt(10)));
            int vitimas = 3 + rnd.nextInt(6);
            for (int v = 0; v < vitimas; v++) {
                Cliente c = clientes.get(rnd.nextInt(400));
                Instant t = dia.plus(Duration.ofMinutes(v * (40 + rnd.nextInt(120))));
                String tipo = tipos[m];
                String id = burla(rnd, c, mula, tipo, t);
                if (p(0.55)) den.add(String.join(",", String.format("REP-%05d", ++seqDen),
                        t.plus(Duration.ofHours(2 + rnd.nextInt(46))).toString(), id, mula, tipo));
            }
        }
        // ---- denúncias falsas ou erradas: compradores insatisfeitos, enganos, vinganças (sobre operações legítimas) ----
        // Gerador separado, para não mudar as operações já geradas com a mesma semente.
        Random rf = new Random(rnd.nextLong() ^ 0x5DEECE66DL);
        List<String> legit = tx.stream().filter(l -> l.contains(",LEGITIMATE,") && Instant.parse(l.split(",")[1])
                .isAfter(inicio.plus(Duration.ofDays(AQUECIMENTO)))).toList();
        for (int k = 0; k < FALSAS; k++) {
            String[] l = legit.get(rf.nextInt(legit.size())).split(",", -1);
            den.add(String.join(",", String.format("REP-F%04d", k + 1), Instant.parse(l[1]).plus(Duration.ofHours(1 + rf.nextInt(47))).toString(),
                    l[0], l[3], rf.nextBoolean() ? "COMMERCE_SCAM" : "OTHER"));
        }
        // ---- v1.6: contas ANTIGAS. Recebem de 8 a 12 pessoas nos primeiros dias, ficam paradas 30+ dias e "acordam". ----
        // Metade são contas-mula alugadas (burla); metade são vendedores sazonais legítimos, com 2 denúncias falsas cada.
        // Gerador separado: as linhas anteriores ficam iguais para a mesma semente.
        Random ra = new Random(rf.nextLong() ^ 0xA11CEL);
        String[] tiposA = {"SOCIAL_ENGINEERING", "FAKE_APP_UPDATE", "COMMERCE_SCAM", "SOCIAL_ENGINEERING", "PAYMENT_REQUEST_SCAM", "PHISHING"};
        for (int k = 0; k < ANTIGAS; k++) {
            for (String kind : new String[]{"ANTIGA", "SAZONAL"}) {
                String acc = String.format("ACC-%s%02d", kind, k + 1);
                int pagadores = 8 + ra.nextInt(5);
                for (int j = 0; j < pagadores; j++) {   // atividade inicial (dias 0 a 4): parece uma conta com clientes
                    Cliente c = clientes.get(ra.nextInt(clientes.size()));
                    Instant t = inicio.plus(Duration.ofDays(ra.nextInt(5))).plus(Duration.ofMinutes(ra.nextInt(14 * 60)));
                    linha(t, c, acc, c.habitual() * (0.3 + ra.nextDouble() * 0.7), "TRANSFER", "CUSTOMER_INITIATED", null, c.dispositivo(),
                            false, false, false, false, "LEGITIMATE", "");
                }
                Instant dia = inicio.plus(Duration.ofDays(35 + ra.nextInt(DIAS - 37))).plus(Duration.ofHours(1 + ra.nextInt(9)));
                int n = 3 + ra.nextInt(kind.equals("ANTIGA") ? 6 : 4);
                List<String> ids = new ArrayList<>();
                for (int v = 0; v < n; v++) {
                    Cliente c = clientes.get(ra.nextInt(clientes.size()));
                    Instant t = dia.plus(Duration.ofMinutes(v * (40 + ra.nextInt(120))));
                    if (kind.equals("SAZONAL")) {
                        ids.add(linha(t, c, acc, c.habitual() * (0.4 + ra.nextDouble()), "TRANSFER", "CUSTOMER_INITIATED", null, c.dispositivo(),
                                ra.nextDouble() < 0.06, false, false, false, "LEGITIMATE", ""));
                        continue;
                    }
                    String tipo = tiposA[k % tiposA.length];
                    String id = burla(ra, c, acc, tipo, t);
                    if (ra.nextDouble() < 0.55) den.add(String.join(",", String.format("REP-A%04d", ++seqDen),
                            t.plus(Duration.ofHours(2 + ra.nextInt(46))).toString(), id, acc, tipo));
                }
                if (kind.equals("SAZONAL"))   // 2 denúncias falsas sobre o vendedor sazonal
                    for (int d = 0; d < 2 && d < ids.size(); d++) {
                        String[] l = tx.stream().filter(x -> x.startsWith(ids.get(0) + ",")).findFirst().get().split(",");
                        String idd = ids.get(d);
                        den.add(String.join(",", String.format("REP-S%04d", ++seqDen),
                                Instant.parse(l[1]).plus(Duration.ofHours(3 + d * 5)).toString(), idd, acc, "COMMERCE_SCAM"));
                    }
            }
        }
        return this;
    }

    /** Uma operação de burla com os sinais típicos do tipo (o mesmo modelo para contas-mula novas e antigas). */
    String burla(Random r, Cliente c, String conta, String tipo, Instant t) {
        boolean sdk = c.temSdk();
        String txType = "TRANSFER", ini = "CUSTOMER_INITIATED";
        double valor; Double ratio = null; String disp = c.dispositivo();
        Boolean call = false, remote = false, overlay = false, side = false;
        switch (tipo) {
            case "FAKE_APP_UPDATE" -> { valor = c.habitual() * (2 + r.nextDouble() * 8); ratio = 0.85 + r.nextDouble() * 0.15;
                remote = r.nextDouble() < 0.55; overlay = r.nextDouble() < 0.40; side = r.nextDouble() < 0.70; if (r.nextDouble() < 0.2) disp = c.dispositivo() + "-NOVO"; }
            case "SOCIAL_ENGINEERING" -> { valor = c.habitual() * (3 + r.nextDouble() * 7); call = r.nextDouble() < 0.70; if (r.nextDouble() < 0.5) ratio = 0.8 + r.nextDouble() * 0.2; }
            case "PAYMENT_REQUEST_SCAM" -> { valor = c.habitual() * (0.5 + r.nextDouble() * 2); txType = "PAYMENT_REQUEST"; ini = "THIRD_PARTY_REQUEST"; call = r.nextDouble() < 0.6; }
            case "PHISHING" -> { valor = c.habitual() * (2 + r.nextDouble() * 5); disp = c.dispositivo() + "-NOVO"; ratio = 0.8 + r.nextDouble() * 0.2; }
            default -> { valor = c.habitual() * (0.5 + r.nextDouble() * 3); call = r.nextDouble() < 0.1; }
        }
        return linha(t, c, conta, valor, txType, ini, ratio, disp, sdk ? call : null, sdk ? remote : null, sdk ? overlay : null, sdk ? side : null, "FRAUD", tipo);
    }

    String linha(Instant t, Cliente c, String dest, double v, String tipo, String ini, Double ratio, String disp,
                 Boolean call, Boolean remote, Boolean overlay, Boolean side, String label, String fraudType) {
        if (!c.temSdk()) { call = null; remote = null; overlay = null; side = null; }
        String id = String.format("TX-%06d", ++seqTx);
        tx.add(String.join(",", id, t.toString(), c.id(), dest, String.format(Locale.ROOT, "%.2f", v), tipo, ini,
                "MCX_EXPRESS", ratio == null ? "" : String.format(Locale.ROOT, "%.2f", ratio), disp,
                s(call), s(remote), s(overlay), s(side), label, fraudType));
        return id;
    }

    static String s(Boolean b) { return b == null ? "" : b.toString(); }

    void escrever(Path dir) throws IOException {
        Files.createDirectories(dir);
        List<String> ord = new ArrayList<>(tx);
        ord.sort(Comparator.comparing(l -> l.split(",")[1]));
        List<String> out = new ArrayList<>(); out.add(CABECALHO_TX); out.addAll(ord);
        Files.write(dir.resolve("transacoes.csv"), out);
        List<String> d = new ArrayList<>(den); d.sort(Comparator.comparing(l -> l.split(",")[1]));
        List<String> o2 = new ArrayList<>(); o2.add(CABECALHO_DEN); o2.addAll(d);
        Files.write(dir.resolve("denuncias.csv"), o2);
    }
}
