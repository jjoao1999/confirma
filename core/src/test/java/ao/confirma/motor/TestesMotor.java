package ao.confirma.motor;

import ao.confirma.motor.Operacao.*;

/** Testes simples do motor (sem dependências externas). Correr: java ao.confirma.motor.TestesMotor */
public final class TestesMotor {

    private static int falhas = 0, total = 0;

    public static void main(String[] args) {
        MotorRisco m = new MotorRisco();

        // 1. Exemplo do contrato OpenAPI: 15 + 20 + 20 + 5 + 15 = 75 -> CONFIRMAR
        Resultado r1 = m.avaliar(op(true, EstadoRede.SEM_DENUNCIA, FaixaMontante.B, PercentagemSaldo.MAIS_DE_80, 2.0,
                true, false, false, true, false, false, false, false, 2));
        verifica("exemplo OpenAPI = 75", r1.pontuacao() == 75);
        verifica("exemplo OpenAPI = CONFIRMAR", r1.decisao() == Decisao.CONFIRMAR);

        // 2. Operação limpa -> PERMITIR, 0 pontos, sem mensagem
        Resultado r2 = m.avaliar(op(false, EstadoRede.SEM_DENUNCIA, FaixaMontante.A, PercentagemSaldo.ATE_50, 1.0,
                false, false, false, true, false, false, false, false, 14));
        verifica("limpa = 0 pontos", r2.pontuacao() == 0);
        verifica("limpa = PERMITIR", r2.decisao() == Decisao.PERMITIR && r2.mensagemCliente() == null);

        // 3. Acesso remoto ativo -> regra fixa BLOQUEAR
        Resultado r3 = m.avaliar(op(false, EstadoRede.SEM_DENUNCIA, FaixaMontante.A, PercentagemSaldo.ATE_50, 1.0,
                false, false, false, true, true, false, false, false, 14));
        verifica("acesso remoto = BLOQUEAR", r3.decisao() == Decisao.BLOQUEAR);
        verifica("acesso remoto = regra fixa", "ACESSO_REMOTO_EM_SAIDA".equals(r3.regraFixaAplicada()));

        // 4. Autorização pedida por terceiro, sozinha (25 pontos) -> regra fixa PAUSAR
        Resultado r4 = m.avaliar(op(false, EstadoRede.SEM_DENUNCIA, FaixaMontante.A, PercentagemSaldo.ATE_50, 1.0,
                false, false, false, true, false, false, true, false, 14));
        verifica("autorização terceiro = PAUSAR", r4.decisao() == Decisao.PAUSAR);
        verifica("autorização terceiro = mensagem de pagamento",
                r4.mensagemCliente().startsWith("Atenção: esta operação tira dinheiro"));

        // 5. Beneficiário confirmado em vários bancos, não novo (50 pontos = PAUSAR) -> regra sobe para CONFIRMAR
        Resultado r5 = m.avaliar(op(false, EstadoRede.CONFIRMADO_VARIOS_BANCOS, FaixaMontante.A, PercentagemSaldo.ATE_50, 1.0,
                false, false, false, true, false, false, false, false, 14));
        verifica("vários bancos = CONFIRMAR", r5.decisao() == Decisao.CONFIRMAR);

        // 6. Máximo de 100 pontos
        Resultado r6 = m.avaliar(op(true, EstadoRede.CONFIRMADO_VARIOS_BANCOS, FaixaMontante.C, PercentagemSaldo.MAIS_DE_80, 5.0,
                true, true, true, false, true, true, true, true, 3));
        verifica("máximo 100", r6.pontuacao() == 100);

        // 7. SPTR (faixa E) com beneficiário novo e pouco mais -> pelo menos CONFIRMAR
        Resultado r7 = m.avaliar(op(true, EstadoRede.SEM_DENUNCIA, FaixaMontante.E, PercentagemSaldo.ATE_50, 1.0,
                false, false, false, true, false, false, false, false, 11));
        verifica("SPTR + beneficiário novo = CONFIRMAR", r7.decisao() == Decisao.CONFIRMAR);

        // 8. v0.3: exemplo do contrato = 10 + 20 + 20 + 5 + 15 = 70 -> CONFIRMAR
        MotorRisco m3 = new MotorRisco(Config.V03_P45);
        Resultado r8 = m3.avaliar(op(true, EstadoRede.SEM_DENUNCIA, FaixaMontante.B, PercentagemSaldo.MAIS_DE_80, 2.0,
                true, false, false, true, false, false, false, false, 2));
        verifica("v0.3 exemplo OpenAPI = 70 CONFIRMAR", r8.pontuacao() == 70 && r8.decisao() == Decisao.CONFIRMAR);

        // 9. v0.3: 35 pontos (beneficiário novo 10 + em chamada 15 + 50-80% do saldo 10) -> AVISAR, sem pausa
        Resultado r9 = m3.avaliar(op(true, EstadoRede.SEM_DENUNCIA, FaixaMontante.A, PercentagemSaldo.DE_50_A_80, 1.0,
                false, false, true, true, false, false, false, false, 14));
        verifica("v0.3 35 pontos = AVISAR sem pausa", r9.pontuacao() == 35 && r9.decisao() == Decisao.AVISAR && r9.pausaSegundos() == null);

        // 10. v0.3: campanha sozinha não conta
        Resultado r10 = m3.avaliar(op(false, EstadoRede.SEM_DENUNCIA, FaixaMontante.A, PercentagemSaldo.ATE_50, 1.0,
                false, false, false, true, false, false, false, true, 14));
        verifica("v0.3 campanha sozinha = 0 pontos", r10.pontuacao() == 0);

        System.out.printf("%d/%d testes passaram%n", total - falhas, total);
        if (falhas > 0) System.exit(1);
    }

    static Operacao op(boolean novo, EstadoRede rede, FaixaMontante faixa, PercentagemSaldo pct, double mult,
                       boolean dispNovo, boolean primeira, boolean chamada, boolean appOficial, boolean remoto,
                       boolean ecra, boolean terceiro, boolean campanha, int hora) {
        return new Operacao(Operacao.TipoOperacao.TRANSFERENCIA, novo, rede, faixa, pct, mult, dispNovo, primeira,
                chamada, appOficial, remoto, ecra, terceiro, campanha, hora);
    }

    static void verifica(String nome, boolean ok) {
        total++;
        if (!ok) { falhas++; System.out.println("FALHOU: " + nome); }
    }
}
