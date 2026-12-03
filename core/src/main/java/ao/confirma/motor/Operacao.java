package ao.confirma.motor;

/**
 * Sinais de uma operação, tal como chegam à API (POST /v1/avaliacoes).
 * Não contém identidades: o beneficiário chega só como "novo sim/não" e o estado na rede.
 */
public record Operacao(
        TipoOperacao tipo,
        boolean beneficiarioNovo,
        EstadoRede estadoRede,
        FaixaMontante faixa,
        PercentagemSaldo percentagemSaldo,
        double multiploHabitual,
        boolean dispositivoNovo,
        boolean primeiraOperacaoAposAdesao,
        boolean emChamada,
        boolean appOficial,
        boolean acessoRemotoAtivo,
        boolean ecraSobreposto,
        boolean autorizacaoPedidaPorTerceiro,
        boolean campanhaAtiva,
        int horaLocal) {

    public enum TipoOperacao { TRANSFERENCIA, PAGAMENTO, AUTORIZACAO_PAGAMENTO, LEVANTAMENTO_SEM_CARTAO, LEVANTAMENTO_ATM }

    public enum EstadoRede { SEM_DENUNCIA, DENUNCIADO, CONFIRMADO, CONFIRMADO_VARIOS_BANCOS }

    /** A < 50 mil Kz; B 50 mil–500 mil; C 500 mil–5 M; D 5 M–50 M; E >= 50 M (SPTR). */
    public enum FaixaMontante { A, B, C, D, E }

    public enum PercentagemSaldo { ATE_50, DE_50_A_80, MAIS_DE_80 }
}
