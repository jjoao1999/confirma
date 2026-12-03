package ao.confirma.motor;

import ao.confirma.motor.Operacao.EstadoRede;
import ao.confirma.motor.Operacao.FaixaMontante;
import ao.confirma.motor.Operacao.PercentagemSaldo;

import java.util.ArrayList;
import java.util.List;

/**
 * Motor de risco do Confirma. A versão (pontos e limiares) vem de {@link Config}.
 * Implementa exatamente o separador "API — Lógica" do documento do projeto:
 * 16 sinais com pontos, 2 bónus de combinação, máximo de 100 pontos,
 * 4 decisões e 4 regras fixas que só sobem a decisão.
 */
public final class MotorRisco {

    public static final String V01 = Config.V01.nome();
    public static final String V02 = Config.V02.nome();
    private static final int PAUSA_SEGUNDOS = 60;

    private final Config cfg;

    public MotorRisco() { this(Config.V01); }

    public MotorRisco(String versao) { this(Config.porNome(versao)); }

    public MotorRisco(Config cfg) { this.cfg = cfg; }

    public String versao() { return cfg.nome(); }

    public Resultado avaliar(Operacao op) {
        List<Resultado.MotivoPontos> motivos = new ArrayList<>();

        if (op.beneficiarioNovo()) add(motivos, "BENEFICIARIO_NOVO", cfg.pontosBeneficiarioNovo());
        switch (op.estadoRede()) {
            case DENUNCIADO -> add(motivos, "BENEFICIARIO_DENUNCIADO", 20);
            case CONFIRMADO -> add(motivos, "BENEFICIARIO_CONFIRMADO", 40);
            case CONFIRMADO_VARIOS_BANCOS -> add(motivos, "BENEFICIARIO_CONFIRMADO_VARIOS_BANCOS", 50);
            case SEM_DENUNCIA -> { }
        }
        if (op.emChamada()) add(motivos, "CLIENTE_EM_CHAMADA", cfg.pontosEmChamada());
        if (op.dispositivoNovo()) add(motivos, "DISPOSITIVO_NOVO", 20);
        if (op.primeiraOperacaoAposAdesao()) add(motivos, "PRIMEIRA_OPERACAO", 15);
        if (op.percentagemSaldo() == PercentagemSaldo.MAIS_DE_80) add(motivos, "PERCENTAGEM_SALDO_ALTA", 20);
        if (op.percentagemSaldo() == PercentagemSaldo.DE_50_A_80) add(motivos, "PERCENTAGEM_SALDO_MEDIA", 10);
        boolean montanteAlto = op.multiploHabitual() >= 3.0;
        if (montanteAlto) add(motivos, "MONTANTE_ACIMA_HABITUAL", 15);
        if (op.acessoRemotoAtivo()) add(motivos, "ACESSO_REMOTO_ATIVO", 40);
        if (op.ecraSobreposto()) add(motivos, "ECRA_SOBREPOSTO", 30);
        if (!op.appOficial()) add(motivos, "APP_NAO_OFICIAL", 40);
        if (op.autorizacaoPedidaPorTerceiro()) add(motivos, "AUTORIZACAO_TERCEIRO", 25);
        if (op.horaLocal() >= 0 && op.horaLocal() < 5) add(motivos, "HORA_ATIPICA", 5);
        boolean sinalForte = motivos.stream().anyMatch(m -> m.pontos() >= 20);
        if (op.campanhaAtiva() && (!cfg.campanhaSoComSinalForte() || sinalForte)) add(motivos, "CAMPANHA_ATIVA", 10);

        // Bónus de combinação
        if (op.emChamada() && op.beneficiarioNovo() && montanteAlto) add(motivos, "PADRAO_CHAMADA_FALSA", 15);
        if (op.dispositivoNovo() && op.percentagemSaldo() == PercentagemSaldo.MAIS_DE_80 && op.beneficiarioNovo())
            add(motivos, "ESVAZIAR_CONTA", 15);

        int pontuacao = Math.min(100, motivos.stream().mapToInt(Resultado.MotivoPontos::pontos).sum());
        Decisao pelosPontos = cfg.daPontuacao(pontuacao);

        // Regras fixas: só sobem a decisão, nunca a baixam
        Decisao minimo = Decisao.PERMITIR;
        String regra = null;
        if (op.acessoRemotoAtivo()) { minimo = Decisao.BLOQUEAR; regra = "ACESSO_REMOTO_EM_SAIDA"; }
        if (op.estadoRede() == EstadoRede.CONFIRMADO_VARIOS_BANCOS && !minimo.peloMenos(Decisao.CONFIRMAR)) {
            minimo = Decisao.CONFIRMAR; regra = "BENEFICIARIO_VARIOS_BANCOS";
        }
        if (op.faixa() == FaixaMontante.E && op.beneficiarioNovo() && !minimo.peloMenos(Decisao.CONFIRMAR)) {
            minimo = Decisao.CONFIRMAR; regra = "SPTR_BENEFICIARIO_NOVO";
        }
        boolean regraTerceiro = op.autorizacaoPedidaPorTerceiro()
                && (!cfg.regraTerceiroSoSeNovo() || op.beneficiarioNovo());
        if (regraTerceiro && !minimo.peloMenos(Decisao.PAUSAR)) {
            minimo = Decisao.PAUSAR; regra = "AUTORIZACAO_TERCEIRO";
        }

        Decisao finalDecisao = pelosPontos.maisForte(minimo);
        String regraAplicada = minimo.ordinal() > pelosPontos.ordinal() ? regra : null;

        String mensagem = finalDecisao == Decisao.PERMITIR ? null : mensagem(op);
        Integer pausa = (finalDecisao == Decisao.PAUSAR || finalDecisao == Decisao.CONFIRMAR) ? PAUSA_SEGUNDOS : null;
        return new Resultado(finalDecisao, pontuacao, List.copyOf(motivos), regraAplicada, mensagem, pausa, cfg.nome());
    }

    /** Mensagem ao cliente pelo motivo mais grave presente. */
    static String mensagem(Operacao op) {
        if (op.acessoRemotoAtivo() || op.ecraSobreposto() || !op.appOficial())
            return "Detetámos uma app a controlar o seu telemóvel. Por segurança, a operação foi retida.";
        if (op.autorizacaoPedidaPorTerceiro())
            return "Atenção: esta operação tira dinheiro da sua conta. Não é um recebimento.";
        if (op.emChamada())
            return "Está ao telefone? O seu banco nunca lhe pede para transferir dinheiro durante uma chamada.";
        if (op.estadoRede() != EstadoRede.SEM_DENUNCIA)
            return "Esta conta foi denunciada por outros clientes como usada em burlas.";
        if (op.percentagemSaldo() == PercentagemSaldo.MAIS_DE_80 && op.beneficiarioNovo())
            return "Vai transferir quase todo o seu saldo para alguém novo. Confirme que é mesmo isto que quer.";
        if (op.dispositivoNovo())
            return "Esta é uma operação num telemóvel novo. Por segurança, o limite está reduzido nas primeiras 24 horas.";
        return "Confirme os dados desta operação antes de continuar.";
    }

    private static void add(List<Resultado.MotivoPontos> l, String codigo, int pontos) {
        l.add(new Resultado.MotivoPontos(codigo, pontos));
    }
}
