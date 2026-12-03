package ao.confirma.engine;

import ao.confirma.engine.Assessment.Recommendation;
import ao.confirma.engine.Signals.RecipientStatus;
import ao.confirma.engine.Signals.TransactionType;

/** Cenários de aceitação da Risk Engine Specification v1.0 (TS-001 a TS-009) + regra P0 da falsa atualização. */
public final class TestesEngineV1 {
    static int ok = 0, falhas = 0;
    static final RiskEngine E = new RiskEngine();

    static Signals.Builder base(String id) {
        return Signals.builder(id).amount(20_000.0).habitualAmount(25_000.0).knownRecipient(true)
                .newDeviceOrCredentials(false).inCall(false).remoteAccess(false).screenOverlay(false)
                .sideloadedApp(false).recipientStatus(RecipientStatus.NO_KNOWN_INDICATORS).corroboratedReports(0);
    }

    public static void main(String[] a) {
        espera("TS-001 transferência habitual", E.evaluate(base("1").build()), Recommendation.ALLOW);
        espera("TS-002 novo destinatário isolado", E.evaluate(base("2").knownRecipient(false).build()), Recommendation.ALLOW);
        espera("TS-003 indicadores moderados (chamada + novo + montante alto)",
                E.evaluate(base("3").knownRecipient(false).inCall(true).amount(100_000.0).build()), Recommendation.WARN);
        Assessment ts4 = E.evaluate(base("TX-000841").amount(250_000.0).knownRecipient(false).nearlyEmptiesAccount(true)
                .recipientStatus(RecipientStatus.CONFIRMED_INCIDENT).corroboratedReports(2).build());
        espera("TS-004 evidências relevantes (exemplo da spec)", ts4, Recommendation.REVIEW);
        verifica("TS-004 pontuação 65 = 15 + 10 + 40", ts4.riskScore() == 65 && ts4.senderScore() == 15
                && ts4.transactionScore() == 10 && ts4.recipientScore() == 40);
        Assessment ts5 = E.evaluate(base("5").type(TransactionType.PAYMENT_REQUEST).requestedByThirdParty(true).build());
        espera("TS-005 autorização legítima", ts5, Recommendation.ALLOW);
        verifica("TS-005 pagamento explícito no ecrã", ts5.customerMessage() != null && ts5.customerMessage().startsWith("Vai pagar"));
        Assessment ts6 = E.evaluate(base("6").type(TransactionType.PAYMENT_REQUEST).requestedByThirdParty(true)
                .knownRecipient(false).inCall(true).build());
        espera("TS-006 pedido suspeito", ts6, Recommendation.WARN);
        verifica("TS-006 mensagem pagar vs receber", ts6.customerMessage().contains("não um recebimento"));
        espera("TS-007 comerciante de alto volume", E.evaluate(base("7").knownRecipient(false).receivingSpike(true)
                .merchantProfile(true).build()), Recommendation.ALLOW);
        Assessment ts8 = E.evaluate(base("8").knownRecipient(false).recipientStatus(RecipientStatus.FLAGGED).corroboratedReports(1).build());
        espera("TS-008 denúncia não verificada", ts8, Recommendation.ALLOW);
        verifica("TS-008 sem pontos por denúncia isolada", ts8.riskFactors().stream().noneMatch(f -> f.code().contains("REPORT")));
        Assessment ts9 = E.evaluate(Signals.builder("9").amount(50_000.0).build());
        espera("TS-009 dados insuficientes", ts9, Recommendation.UNDETERMINED);
        verifica("TS-009 sem pontuação", ts9.riskScore() == null && ts9.missingSignals().contains("known_recipient"));
        Assessment fa = E.evaluate(base("FA").knownRecipient(false).remoteAccess(true).build());
        espera("P0 falsa atualização: acesso remoto -> REVIEW", fa, Recommendation.REVIEW);
        verifica("P0 regra de precedência aplicada", "DEVICE_COMPROMISED_REVIEW".equals(fa.precedenceRule()));
        verifica("Teto do pilar Sender = 35", E.evaluate(base("T").remoteAccess(true).inCall(true).newDeviceOrCredentials(true)
                .amount(900_000.0).build()).senderScore() == 35);
        Assessment desc = E.evaluate(Signals.builder("D").amount(30_000.0).knownRecipient(true).build());
        verifica("Sinal ausente = desconhecido: registado e sem pontos", desc.riskScore() == 0
                && desc.missingSignals().contains("remote_access"));
        espera("Incidente confirmado nunca passa em silêncio", E.evaluate(base("I").knownRecipient(false)
                .recipientStatus(RecipientStatus.CONFIRMED_INCIDENT).build()), Recommendation.WARN);

        Assessment carro = E.evaluate(base("CAR").amount(600_000.0).knownRecipient(false).nearlyEmptiesAccount(true).merchantProfile(true).build());
        espera("Compra de viatura num stand conhecido -> ALLOW", carro, Recommendation.ALLOW);
        Assessment carroP = E.evaluate(base("CAR2").amount(600_000.0).knownRecipient(false).nearlyEmptiesAccount(true).merchantProfile(false).build());
        espera("O mesmo montante a um particular novo -> WARN", carroP, Recommendation.WARN);
        verifica("Comerciante não anula a regra P0", E.evaluate(base("CAR3").amount(600_000.0).knownRecipient(false).merchantProfile(true)
                .remoteAccess(true).build()).recommendation() == Recommendation.REVIEW);
        System.out.printf("%nMotor v1.0: %d testes OK, %d falhas%n", ok, falhas);
        if (falhas > 0) System.exit(1);
    }

    static void espera(String nome, Assessment r, Recommendation esperado) {
        verifica(nome + " -> " + esperado + " (obtido " + r.recommendation() + ", " + r.riskScore() + " pts)",
                r.recommendation() == esperado);
    }

    static void verifica(String nome, boolean cond) {
        if (cond) { ok++; System.out.println("  OK    " + nome); } else { falhas++; System.out.println("  FALHA " + nome); }
    }
}
