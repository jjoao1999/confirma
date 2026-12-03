package ao.confirma.simulacao;

import ao.confirma.motor.Config;
import ao.confirma.motor.Decisao;
import ao.confirma.motor.MotorRisco;
import ao.confirma.motor.Operacao;
import ao.confirma.motor.Operacao.*;
import ao.confirma.motor.Resultado;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Simulação do Kianda Bank (banco FICTÍCIO, dados FICTÍCIOS).
 *
 * 1.000 clientes, 5.000 operações legítimas e 180 tentativas de burla de 6 tipos
 * (a troca de cartão no ATM saiu do âmbito a 30/11/2026).
 * As probabilidades dos sinais são HIPÓTESES escritas à mão a partir dos 13 relatos
 * públicos recolhidos na Descoberta; não vêm de dados reais de nenhum banco.
 * Semente fixa: o mesmo resultado em cada execução.
 */
public final class SimuladorKianda {

    static final long SEMENTE = 2026L;
    static final int CLIENTES = 1_000, LEGITIMAS = 5_000;

    /** Tipo de burla -> número de tentativas (total 200). */
    static final LinkedHashMap<String, Integer> BURLAS = new LinkedHashMap<>();
    static {
        BURLAS.put("Chamada falsa do banco/EMIS", 45);
        BURLAS.put("Falsa atualização do MCX Express", 40);
        BURLAS.put("SMS/WhatsApp com link ou página falsa", 30);
        BURLAS.put("Operações por autorizar (pedido de terceiro)", 25);
        BURLAS.put("Comércio / pagamento antecipado", 25);
        // "Troca de cartão no ATM" saiu do âmbito a 30/11/2026: é uma burla física, sem sinais no canal digital.
        BURLAS.put("Transferência 'por engano'", 15);
    }

    final Random rnd;
    final long semente;
    final MotorRisco motor;

    SimuladorKianda(String versao) { this(Config.porNome(versao), SEMENTE); }

    SimuladorKianda(Config cfg, long semente) {
        this.motor = new MotorRisco(cfg);
        this.semente = semente;
        this.rnd = new Random(semente);
    }

    record Gerado(String tipo, boolean burla, int cliente, Operacao op) { }

    record Caso(String tipo, boolean burla, int cliente, Operacao op, Resultado r) { }

    /** Argumentos: [versão do motor] [semente] [pasta de saída] */
    public static void main(String[] args) throws IOException {
        String versao = args.length > 0 ? args[0] : MotorRisco.V01;
        long semente = args.length > 1 ? Long.parseLong(args[1]) : SEMENTE;
        Path saida = Path.of(args.length > 2 ? args[2] : "resultados/" + versao + "-semente-" + semente);
        Files.createDirectories(saida);
        new SimuladorKianda(Config.porNome(versao), semente).correr(saida);
    }

    /** Gera as operações (não depende da versão do motor: todas as versões veem os mesmos dados). */
    List<Gerado> gerar() {
        List<Gerado> l = new ArrayList<>();
        for (int i = 0; i < LEGITIMAS; i++) l.add(new Gerado("Legítima", false, rnd.nextInt(CLIENTES), legitima()));
        for (var e : BURLAS.entrySet())
            for (int i = 0; i < e.getValue(); i++) l.add(new Gerado(e.getKey(), true, rnd.nextInt(CLIENTES), burla(e.getKey())));
        return l;
    }

    List<Caso> avaliar(List<Gerado> dados) {
        return dados.stream().map(g -> new Caso(g.tipo(), g.burla(), g.cliente(), g.op(), motor.avaliar(g.op()))).toList();
    }

    void correr(Path saida) throws IOException {
        relatorio(avaliar(gerar()), saida);
    }

    // ---------- Operações legítimas ----------
    Operacao legitima() {
        boolean terceiro = p(0.08); // pagamentos a comerciantes pedidos pelo próprio comerciante
        boolean dispNovo = p(0.02);
        return new Operacao(
                terceiro ? TipoOperacao.AUTORIZACAO_PAGAMENTO : TipoOperacao.TRANSFERENCIA,
                p(0.25),
                escolhe(new EstadoRede[]{EstadoRede.SEM_DENUNCIA, EstadoRede.DENUNCIADO, EstadoRede.CONFIRMADO},
                        new double[]{0.993, 0.006, 0.001}),
                escolhe(FaixaMontante.values(), new double[]{0.60, 0.30, 0.08, 0.018, 0.002}),
                escolhe(PercentagemSaldo.values(), new double[]{0.85, 0.10, 0.05}),
                p(0.06) ? 3 + rnd.nextDouble() * 4 : 0.2 + rnd.nextDouble() * 2.5,
                dispNovo, dispNovo && p(0.40),
                p(0.08),          // falar ao telefone enquanto paga é normal
                !p(0.01),         // app fora da loja oficial (raro)
                p(0.003),         // app de apoio remoto legítima (raro)
                p(0.01),          // bolhas de chat, filtros de ecrã
                terceiro,
                p(0.10),          // campanha ativa no canal
                p(0.04) ? rnd.nextInt(5) : 6 + rnd.nextInt(18));
    }

    // ---------- Tentativas de burla ----------
    Operacao burla(String tipo) {
        return switch (tipo) {
            case "Chamada falsa do banco/EMIS" -> new Operacao(TipoOperacao.TRANSFERENCIA,
                    p(0.90), rede(0.30, 0.20, 0.10), faixa(0.2, 0.5, 0.25, 0.05),
                    pct(0.25, 0.25, 0.50), mult(0.70), p(0.05), false,
                    p(0.70), true, false, false, false, p(0.30), hora(0.10));
            case "Falsa atualização do MCX Express" -> new Operacao(TipoOperacao.TRANSFERENCIA,
                    p(0.90), rede(0.30, 0.15, 0.05), faixa(0.1, 0.4, 0.45, 0.05),
                    pct(0.10, 0.15, 0.75), mult(0.75), p(0.20), false,
                    false, !p(0.30), p(0.55), p(0.40), false, p(0.50), hora(0.40));
            case "SMS/WhatsApp com link ou página falsa" -> new Operacao(TipoOperacao.TRANSFERENCIA,
                    p(0.95), rede(0.40, 0.20, 0.10), faixa(0.1, 0.45, 0.4, 0.05),
                    pct(0.15, 0.15, 0.70), mult(0.60), p(0.85), p(0.70),
                    false, true, false, false, false, p(0.30), hora(0.35));
            case "Operações por autorizar (pedido de terceiro)" -> new Operacao(TipoOperacao.AUTORIZACAO_PAGAMENTO,
                    p(0.80), rede(0.25, 0.10, 0.05), faixa(0.5, 0.45, 0.05, 0),
                    pct(0.75, 0.15, 0.10), mult(0.30), false, false,
                    p(0.60), true, false, false, p(0.95), p(0.20), hora(0.05));
            case "Comércio / pagamento antecipado" -> new Operacao(TipoOperacao.TRANSFERENCIA,
                    p(0.95), rede(0.35, 0.15, 0.05), faixa(0.6, 0.35, 0.05, 0),
                    pct(0.65, 0.20, 0.15), mult(0.35), false, false,
                    p(0.10), true, false, false, false, p(0.10), hora(0.05));
            case "Troca de cartão no ATM" -> new Operacao(TipoOperacao.LEVANTAMENTO_ATM,
                    false, EstadoRede.SEM_DENUNCIA, faixa(0.3, 0.6, 0.1, 0),
                    pct(0.30, 0.30, 0.40), mult(0.50), false, false,
                    false, true, false, false, false, p(0.05), hora(0.20));
            case "Transferência 'por engano'" -> new Operacao(TipoOperacao.TRANSFERENCIA,
                    true, rede(0.30, 0.15, 0.05), faixa(0.4, 0.55, 0.05, 0),
                    pct(0.70, 0.20, 0.10), mult(0.40), false, false,
                    p(0.65), true, false, false, false, p(0.10), hora(0.05));
            default -> throw new IllegalArgumentException(tipo);
        };
    }

    // ---------- Relatório ----------
    void relatorio(List<Caso> casos, Path saida) throws IOException {
        List<Caso> burlas = casos.stream().filter(Caso::burla).toList();
        List<Caso> legit = casos.stream().filter(c -> !c.burla()).toList();

        long intercep = burlas.stream().filter(c -> c.r().decisao().peloMenos(Decisao.PAUSAR)).count();
        long paradas = burlas.stream().filter(c -> c.r().decisao().peloMenos(Decisao.CONFIRMAR)).count();
        long falsos = legit.stream().filter(c -> c.r().decisao().peloMenos(Decisao.PAUSAR)).count();
        long fortes = legit.stream().filter(c -> c.r().decisao().peloMenos(Decisao.CONFIRMAR)).count();

        StringBuilder sb = new StringBuilder();
        sb.append("SIMULAÇÃO KIANDA BANK (fictício) — motor ").append(motor.versao())
          .append(", semente ").append(semente).append('\n');
        sb.append(String.format("Burlas: %d | Legítimas: %d%n", burlas.size(), legit.size()));
        sb.append(String.format("Burlas intercetadas (pelo menos PAUSAR): %d = %.1f%%%n", intercep, pct(intercep, burlas.size())));
        sb.append(String.format("Burlas paradas (CONFIRMAR ou BLOQUEAR): %d = %.1f%%%n", paradas, pct(paradas, burlas.size())));
        sb.append(String.format("Falsos alarmes (legítimas com pelo menos PAUSAR): %d = %.1f%%%n", falsos, pct(falsos, legit.size())));
        sb.append(String.format("Legítimas com fricção forte (CONFIRMAR ou BLOQUEAR): %d = %.1f%%%n", fortes, pct(fortes, legit.size())));
        long avisos = legit.stream().filter(c -> c.r().decisao() == Decisao.AVISAR).count();
        sb.append(String.format("Legítimas só com aviso (sem pausa): %d = %.1f%%%n%n", avisos, pct(avisos, legit.size())));

        sb.append("Por tipo de burla: tentativas | intercetadas | paradas\n");
        Map<String, List<Caso>> porTipo = new LinkedHashMap<>();
        for (Caso c : burlas) porTipo.computeIfAbsent(c.tipo(), k -> new ArrayList<>()).add(c);
        StringBuilder csvTipo = new StringBuilder("tipo,tentativas,intercetadas,pct_intercetadas,paradas,pct_paradas\n");
        for (var e : porTipo.entrySet()) {
            long i = e.getValue().stream().filter(c -> c.r().decisao().peloMenos(Decisao.PAUSAR)).count();
            long s = e.getValue().stream().filter(c -> c.r().decisao().peloMenos(Decisao.CONFIRMAR)).count();
            int n = e.getValue().size();
            sb.append(String.format("  %-46s %3d | %3d (%5.1f%%) | %3d (%5.1f%%)%n", e.getKey(), n, i, pct(i, n), s, pct(s, n)));
            csvTipo.append(String.format(Locale.ROOT, "\"%s\",%d,%d,%.1f,%d,%.1f%n", e.getKey(), n, i, pct(i, n), s, pct(s, n)));
        }

        sb.append("\nDecisões nas legítimas: ");
        for (Decisao d : Decisao.values())
            sb.append(d).append('=').append(legit.stream().filter(c -> c.r().decisao() == d).count()).append(' ');
        sb.append("\nDecisões nas burlas:    ");
        for (Decisao d : Decisao.values())
            sb.append(d).append('=').append(burlas.stream().filter(c -> c.r().decisao() == d).count()).append(' ');

        // O que dispara os falsos alarmes
        Map<String, Integer> motivosFalsos = new TreeMap<>();
        legit.stream().filter(c -> c.r().decisao().peloMenos(Decisao.PAUSAR))
             .forEach(c -> c.r().motivos().forEach(m -> motivosFalsos.merge(m.codigo(), 1, Integer::sum)));
        sb.append("\n\nMotivos mais comuns nos falsos alarmes: ");
        motivosFalsos.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(6)
                .forEach(e -> sb.append(e.getKey()).append('=').append(e.getValue()).append(' '));
        sb.append('\n');

        System.out.print(sb);
        Files.writeString(saida.resolve("resumo.txt"), sb.toString());
        Files.writeString(saida.resolve("por_tipo.csv"), csvTipo.toString());
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(saida.resolve("operacoes.csv")))) {
            w.println("tipo,burla,cliente,decisao,pontuacao,regra_fixa,motivos");
            for (Caso c : casos)
                w.printf("\"%s\",%b,KB-%04d,%s,%d,%s,\"%s\"%n", c.tipo(), c.burla(), c.cliente(), c.r().decisao(),
                        c.r().pontuacao(), c.r().regraFixaAplicada() == null ? "" : c.r().regraFixaAplicada(),
                        String.join(" ", c.r().motivos().stream().map(Resultado.MotivoPontos::codigo).toList()));
        }
    }

    // ---------- Auxiliares ----------
    boolean p(double prob) { return rnd.nextDouble() < prob; }

    double pct(long a, long b) { return b == 0 ? 0 : 100.0 * a / b; }

    <T> T escolhe(T[] valores, double[] pesos) {
        double x = rnd.nextDouble(), acc = 0;
        for (int i = 0; i < valores.length; i++) { acc += pesos[i]; if (x < acc) return valores[i]; }
        return valores[valores.length - 1];
    }

    /** Probabilidades de: denunciado (não confirmado), confirmado, confirmado em vários bancos. */
    EstadoRede rede(double denunciado, double confirmado, double varios) {
        return escolhe(EstadoRede.values(), new double[]{1 - denunciado - confirmado - varios, denunciado, confirmado, varios});
    }

    FaixaMontante faixa(double a, double b, double c, double d) {
        return escolhe(FaixaMontante.values(), new double[]{a, b, c, d, Math.max(0, 1 - a - b - c - d)});
    }

    PercentagemSaldo pct(double ate50, double de50a80, double mais80) {
        return escolhe(PercentagemSaldo.values(), new double[]{ate50, de50a80, mais80});
    }

    double mult(double probAlto) { return p(probAlto) ? 3 + rnd.nextDouble() * 6 : 0.5 + rnd.nextDouble() * 2.4; }

    int hora(double probAtipica) { return p(probAtipica) ? rnd.nextInt(5) : 6 + rnd.nextInt(18); }
}
