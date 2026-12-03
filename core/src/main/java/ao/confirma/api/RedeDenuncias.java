package ao.confirma.api;

import ao.confirma.motor.Operacao.EstadoRede;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Rede de denúncias entre bancos (módulo 4) e deteção de campanhas (módulo 6).
 * Guarda só pseudónimos (hash), domínios e nomes de apps; nunca identidades.
 * Regras do separador "API — Lógica":
 *  - denúncia da equipa de fraude de um banco -> CONFIRMADA;
 *  - denúncias de 2 ou mais clientes diferentes sobre o mesmo alvo -> EM_ANALISE;
 *  - não confirmada expira em 12 meses;
 *  - 10 ou mais denúncias do mesmo vetor em 6 horas -> alerta de CAMPANHA para todos os bancos.
 */
public final class RedeDenuncias {

    public static final Duration JANELA_CAMPANHA = Duration.ofHours(6);
    public static final int LIMIAR_CAMPANHA = 10;
    public static final Duration EXPIRACAO = Duration.ofDays(365);

    public enum Estado { RECEBIDA, EM_ANALISE, CONFIRMADA, REJEITADA, EXPIRADA }

    public static final class Denuncia {
        final String id, banco, tipoAlvo, alvo, vetor, origem, denunciante;
        final boolean perdeuDinheiro;
        final Instant criadaEm;
        Estado estado;

        Denuncia(String id, String banco, String tipoAlvo, String alvo, String vetor, String origem,
                 String denunciante, boolean perdeuDinheiro, Instant criadaEm, Estado estado) {
            this.id = id; this.banco = banco; this.tipoAlvo = tipoAlvo; this.alvo = alvo; this.vetor = vetor;
            this.origem = origem; this.denunciante = denunciante; this.perdeuDinheiro = perdeuDinheiro;
            this.criadaEm = criadaEm; this.estado = estado;
        }

        Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("denuncia_id", id);
            m.put("estado", estado);
            m.put("criada_em", criadaEm.toString());
            m.put("expira_em", estado == Estado.CONFIRMADA ? null : criadaEm.plus(EXPIRACAO).toString());
            return m;
        }
    }

    public record Alerta(String id, String tipo, String vetor, Instant criadoEm, String resumo, int denuncias) {
        Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("alerta_id", id);
            m.put("tipo", tipo);
            m.put("vetor", vetor);
            m.put("criado_em", criadoEm.toString());
            m.put("resumo", resumo);
            m.put("denuncias_relacionadas", denuncias);
            return m;
        }
    }

    private final Clock relogio;
    private final List<Denuncia> denuncias = new ArrayList<>();
    private final List<Alerta> alertas = new ArrayList<>();
    private final AtomicLong seq = new AtomicLong();

    public RedeDenuncias(Clock relogio) { this.relogio = relogio; }

    public synchronized Denuncia denunciar(String banco, String tipoAlvo, String alvo, String vetor, String origem,
                                           String denunciante, boolean perdeuDinheiro) {
        Instant agora = relogio.instant();
        boolean equipa = "EQUIPA_FRAUDE_BANCO".equals(origem);
        Denuncia d = new Denuncia("den_" + seq.incrementAndGet(), banco, tipoAlvo, alvo, vetor, origem,
                denunciante, perdeuDinheiro, agora, equipa ? Estado.CONFIRMADA : Estado.RECEBIDA);
        denuncias.add(d);

        if (equipa) {
            alertas.add(new Alerta("al_" + seq.incrementAndGet(), "BENEFICIARIO_CONFIRMADO", vetor, agora,
                    "Um banco confirmou um alvo (" + tipoAlvo + ") usado em burlas", 1));
        } else {
            // 2 ou mais clientes diferentes sobre o mesmo alvo -> EM_ANALISE
            List<Denuncia> mesmas = ativas(alvo).stream().filter(x -> x.estado != Estado.CONFIRMADA).toList();
            long clientes = mesmas.stream().map(x -> x.banco + "/" + x.denunciante).distinct().count();
            if (clientes >= 2) mesmas.forEach(x -> x.estado = Estado.EM_ANALISE);
        }

        // Campanha: 10+ denúncias do mesmo vetor nas últimas 6 horas (todos os bancos), um alerta por janela
        long recentes = denuncias.stream()
                .filter(x -> x.vetor.equals(vetor) && !x.criadaEm.isBefore(agora.minus(JANELA_CAMPANHA))).count();
        boolean jaHaAlerta = alertas.stream().anyMatch(a -> a.tipo().equals("CAMPANHA") && a.vetor().equals(vetor)
                && !a.criadoEm().isBefore(agora.minus(JANELA_CAMPANHA)));
        if (recentes >= LIMIAR_CAMPANHA && !jaHaAlerta) {
            alertas.add(new Alerta("al_" + seq.incrementAndGet(), "CAMPANHA", vetor, agora,
                    "Campanha em curso: " + recentes + " denúncias de " + vetor + " em 6 horas", (int) recentes));
        }
        return d;
    }

    /** Estado de um alvo na rede, usado pela avaliação. */
    public synchronized EstadoRede estado(String alvo) {
        List<Denuncia> l = ativas(alvo);
        Set<String> bancosConfirmaram = l.stream().filter(x -> x.estado == Estado.CONFIRMADA)
                .map(x -> x.banco).collect(Collectors.toSet());
        if (bancosConfirmaram.size() >= 2) return EstadoRede.CONFIRMADO_VARIOS_BANCOS;
        if (bancosConfirmaram.size() == 1) return EstadoRede.CONFIRMADO;
        if (!l.isEmpty()) return EstadoRede.DENUNCIADO;
        return EstadoRede.SEM_DENUNCIA;
    }

    public synchronized boolean dominioDenunciado(String dominio) {
        return !ativas(dominio.toLowerCase(Locale.ROOT)).isEmpty();
    }

    public synchronized boolean campanhaAtiva() {
        Instant limite = relogio.instant().minus(JANELA_CAMPANHA);
        return alertas.stream().anyMatch(a -> a.tipo().equals("CAMPANHA") && !a.criadoEm().isBefore(limite));
    }

    public synchronized Optional<Denuncia> obter(String id) {
        return denuncias.stream().filter(d -> d.id.equals(id)).findFirst();
    }

    public synchronized List<Alerta> alertas(Instant desde, String tipo) {
        return alertas.stream()
                .filter(a -> desde == null || !a.criadoEm().isBefore(desde))
                .filter(a -> tipo == null || a.tipo().equals(tipo))
                .toList();
    }

    /** Denúncias não rejeitadas e não expiradas sobre um alvo. */
    private List<Denuncia> ativas(String alvo) {
        Instant agora = relogio.instant();
        for (Denuncia d : denuncias)
            if (d.estado != Estado.CONFIRMADA && d.estado != Estado.REJEITADA && d.criadaEm.plus(EXPIRACAO).isBefore(agora))
                d.estado = Estado.EXPIRADA;
        return denuncias.stream()
                .filter(d -> alvo != null && alvo.equals(d.alvo))
                .filter(d -> d.estado != Estado.REJEITADA && d.estado != Estado.EXPIRADA)
                .toList();
    }
}
