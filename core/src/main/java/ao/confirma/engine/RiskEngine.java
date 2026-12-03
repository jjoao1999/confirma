package ao.confirma.engine;

import ao.confirma.engine.Assessment.*;
import ao.confirma.engine.Signals.RecipientStatus;
import ao.confirma.engine.Signals.TransactionType;

import java.util.ArrayList;
import java.util.List;

/**
 * Confirma Engine v1.0 — Rule-Based Risk Engine (Risk Engine Specification v1.0, 01/12/2026).
 *
 * R = S + T + D, com tetos: Sender 35, Transaction 25, Recipient 40.
 * ALLOW 0–29 · WARN 30–59 · REVIEW 60–100 · UNDETERMINED se faltarem dados essenciais.
 * Regras de precedência (decisão do PM de 01/12/2026) só sobem a recomendação, nunca descem.
 * Pesos são hipóteses experimentais em ambiente simulado, não probabilidades de fraude.
 */
public final class RiskEngine {

    public static final String POLICY_VERSION = "1.0-sandbox";
    /** true = variante A (qualquer sinal do telemóvel força REVIEW); false = variante B. */
    public static boolean STRICT_DEVICE_RULE = Boolean.parseBoolean(System.getProperty("confirma.strictDevice", "false"));
    /** Calibração 01/12/2026: montante alto pago a um comerciante estabelecido não conta, por si só, como risco. */
    public static boolean MERCHANT_AMOUNT_EXEMPT = Boolean.parseBoolean(System.getProperty("confirma.merchantExempt", "true"));
    static final int CAP_SENDER = 35, CAP_TRANSACTION = 25, CAP_RECIPIENT = 40;

    private final Policy policy;
    public RiskEngine() { this(Policy.BASE); }
    public RiskEngine(Policy policy) { this.policy = policy; }
    public Policy policy() { return policy; }

    public Assessment evaluate(Signals s) {
        // ---- Dados essenciais (RN-009, TS-009) ----
        List<String> missing = new ArrayList<>();
        if (s.amount() == null) missing.add("amount");
        if (s.type() == null) missing.add("transaction_type");
        if (s.knownRecipient() == null) missing.add("known_recipient");
        boolean essentialMissing = !missing.isEmpty();
        // Sinais opcionais desconhecidos: ficam registados, valem 0 pontos, e não contam como "seguro".
        for (var e : new Object[][]{{"in_call", s.inCall()}, {"remote_access", s.remoteAccess()},
                {"screen_overlay", s.screenOverlay()}, {"sideloaded_app", s.sideloadedApp()},
                {"new_device_or_credentials", s.newDeviceOrCredentials()}, {"habitual_amount", s.habitualAmount()},
                {"recipient_status", s.recipientStatus()}})
            if (e[1] == null) missing.add((String) e[0]);

        List<Factor> f = new ArrayList<>();

        // ---- Sender Intelligence (teto 35) ----
        boolean merchantExempt = policy.merchantAmountExempt() && isTrue(s.merchantProfile());
        if (!merchantExempt && s.amount() != null && s.habitualAmount() != null && s.habitualAmount() > 0
                && s.amount() >= 3 * s.habitualAmount())
            f.add(new Factor("UNUSUAL_SENDER_BEHAVIOR", Pillar.SENDER, policy.weight("UNUSUAL_SENDER_BEHAVIOR"), "Montante fora do habitual do cliente (≥ 3×)"));
        if (isTrue(s.newDeviceOrCredentials()))
            f.add(new Factor("RECENT_ACCESS_CHANGE", Pillar.SENDER, policy.weight("RECENT_ACCESS_CHANGE"), "Dispositivo ou credenciais alterados há menos de 24 h"));
        if (isTrue(s.atypicalFrequency()))
            f.add(new Factor("ATYPICAL_FREQUENCY", Pillar.SENDER, policy.weight("ATYPICAL_FREQUENCY"), "Frequência de operações fora do habitual"));
        if (isTrue(s.inCall()))
            f.add(new Factor("CUSTOMER_IN_CALL", Pillar.SENDER, policy.weight("CUSTOMER_IN_CALL"), "Cliente em chamada durante a operação (SDK)"));
        boolean compromised = isTrue(s.remoteAccess()) || isTrue(s.screenOverlay()) || isTrue(s.sideloadedApp());
        if (compromised)
            f.add(new Factor("DEVICE_COMPROMISED", Pillar.SENDER, policy.weight("DEVICE_COMPROMISED"), "Acesso remoto, ecrã sobreposto ou app fora da loja oficial (SDK)"));

        // ---- Transaction Intelligence (teto 25) ----
        boolean newRecipient = isFalse(s.knownRecipient());
        if (s.type() == TransactionType.PAYMENT_REQUEST && isTrue(s.requestedByThirdParty()) && newRecipient)
            f.add(new Factor("THIRD_PARTY_PAYMENT_REQUEST", Pillar.TRANSACTION, policy.weight("THIRD_PARTY_PAYMENT_REQUEST"), "Pedido de pagamento iniciado por terceiro desconhecido"));
        if (isTrue(s.nearlyEmptiesAccount()) && !merchantExempt)
            f.add(new Factor("UNUSUAL_TRANSACTION_PATTERN", Pillar.TRANSACTION, policy.weight("UNUSUAL_TRANSACTION_PATTERN"), "Operação de 80% ou mais do saldo"));
        if (isTrue(s.atypicalHour()))
            f.add(new Factor("ATYPICAL_HOUR", Pillar.TRANSACTION, policy.weight("ATYPICAL_HOUR"), "Hora atípica (00h–05h)"));

        // ---- Recipient Intelligence (teto 40) ----
        if (newRecipient)
            f.add(new Factor("NEW_RECIPIENT", Pillar.RECIPIENT, policy.weight("NEW_RECIPIENT"), "Sem relação anterior com o destinatário"));
        RecipientStatus st = s.recipientStatus();
        if (st == RecipientStatus.CONFIRMED_INCIDENT)
            f.add(new Factor("RELEVANT_CONFIRMED_INCIDENT", Pillar.RECIPIENT, policy.weight("RELEVANT_CONFIRMED_INCIDENT"), "Incidente confirmado envolvendo o destinatário"));
        if (st == RecipientStatus.UNDER_INVESTIGATION)
            f.add(new Factor("RECIPIENT_UNDER_INVESTIGATION", Pillar.RECIPIENT, policy.weight("RECIPIENT_UNDER_INVESTIGATION"), "Destinatário em investigação"));
        if (s.corroboratedReports() != null && s.corroboratedReports() >= 2 && st != RecipientStatus.DISMISSED)
            f.add(new Factor("CORROBORATED_FRAUD_REPORTS", Pillar.RECIPIENT, policy.weight("CORROBORATED_FRAUD_REPORTS"), "Duas ou mais denúncias corroboradas"));
        // Denúncia na app ligada a um pagamento real (v1.4). Desligada na política base (peso 0): só entra se um
        // gestor a aprovar. Nunca conta contra comerciantes, nem depois de o caso ser arquivado (DISMISSED).
        if (policy.weight("LINKED_APP_REPORT") > 0 && s.linkedAppReports() != null && s.linkedAppReports() >= 1
                && s.corroboratedReports() != null && s.corroboratedReports() < 2
                && !isTrue(s.merchantProfile()) && st != RecipientStatus.DISMISSED)
            f.add(new Factor("LINKED_APP_REPORT", Pillar.RECIPIENT, policy.weight("LINKED_APP_REPORT"), "Denúncia recente feita na app, ligada a um pagamento real"));
        // TS-007: o volume de um comerciante conhecido não é penalizado só por si.
        if (isTrue(s.receivingSpike()) && !isTrue(s.merchantProfile()))
            f.add(new Factor("RECEIVING_SPIKE", Pillar.RECIPIENT, policy.weight("RECEIVING_SPIKE"), "Aumento súbito de recebimentos de pessoas novas"));

        int sScore = Math.min(CAP_SENDER, sum(f, Pillar.SENDER));
        int tScore = Math.min(CAP_TRANSACTION, sum(f, Pillar.TRANSACTION));
        int rScore = Math.min(CAP_RECIPIENT, sum(f, Pillar.RECIPIENT));
        int total = sScore + tScore + rScore;

        // ---- Regras de precedência ----
        String rule = null;
        Recommendation rec;
        // Variante B (calibração 01/12/2026): acesso remoto -> sempre REVIEW; ecrã sobreposto ou app fora da loja
        // só forçam REVIEW quando o dinheiro vai para alguém novo (bolhas de chat e apps legítimas são comuns).
        boolean forceReview = policy.strictDeviceRule() ? compromised
                : isTrue(s.remoteAccess()) || (compromised && newRecipient);
        if (forceReview) {                       // Decisão 3 (01/12/2026): falsa atualização é P0
            rec = Recommendation.REVIEW;
            rule = "DEVICE_COMPROMISED_REVIEW";
        } else if (essentialMissing) {           // TS-009: sem falsa indicação de segurança
            return new Assessment(s.transactionId(), null, RiskLevel.UNKNOWN, Recommendation.UNDETERMINED,
                    sScore, tScore, rScore, f, null, missing,
                    "Não foi possível avaliar esta operação. O seu banco aplica as regras de segurança habituais.",
                    policy.version());
        } else {
            rec = total >= policy.reviewMin() ? Recommendation.REVIEW : total >= policy.warnMin() ? Recommendation.WARN : Recommendation.ALLOW;
            if (st == RecipientStatus.CONFIRMED_INCIDENT && newRecipient && rec == Recommendation.ALLOW) {
                rec = Recommendation.WARN;       // um incidente confirmado nunca passa em silêncio
                rule = "CONFIRMED_INCIDENT_MIN_WARN";
            }
        }
        RiskLevel level = switch (rec) {
            case ALLOW -> RiskLevel.LOW; case WARN -> RiskLevel.MODERATE; case REVIEW -> RiskLevel.HIGH;
            case UNDETERMINED -> RiskLevel.UNKNOWN;
        };
        return new Assessment(s.transactionId(), total, level, rec, sScore, tScore, rScore, f, rule, missing,
                message(rec, f, s), policy.version());
    }

    /** Mensagem ao cliente: a do factor mais forte; a clareza de "pagar vs receber" é permanente (Smart Authorization). */
    static String message(Recommendation rec, List<Factor> f, Signals s) {
        if (rec == Recommendation.ALLOW) {
            return s.type() == TransactionType.PAYMENT_REQUEST
                    ? "Vai pagar este valor. O dinheiro sai da sua conta." : null;
        }
        if (has(f, "DEVICE_COMPROMISED"))
            return "Detetámos uma app a controlar o seu telemóvel. O Multicaixa Express e o seu banco nunca pedem atualizações por notificação ou mensagem. A operação ficou em revisão.";
        if (has(f, "THIRD_PARTY_PAYMENT_REQUEST"))
            return "Atenção: isto é um pagamento seu, não um recebimento. O dinheiro sai da sua conta.";
        if (has(f, "CUSTOMER_IN_CALL"))
            return "Está ao telefone? O seu banco nunca lhe pede transferências nem códigos por chamada. Se alguém lhe disse para ignorar este aviso, é burla.";
        if (has(f, "CORROBORATED_FRAUD_REPORTS") || has(f, "RELEVANT_CONFIRMED_INCIDENT"))
            return "Esta conta foi associada a denúncias de burla. Confirme que conhece o destinatário.";
        if (has(f, "LINKED_APP_REPORT"))
            return "Esta conta foi denunciada há pouco por outro cliente. Pode ser engano, mas confirme que conhece o destinatário antes de enviar.";
        if (has(f, "UNUSUAL_TRANSACTION_PATTERN"))
            return "Vai transferir quase todo o seu saldo para alguém novo. Confirme que é mesmo isto que quer.";
        return "Confirme que conhece o destinatário antes de continuar.";
    }

    static boolean isTrue(Boolean b) { return Boolean.TRUE.equals(b); }
    static boolean isFalse(Boolean b) { return Boolean.FALSE.equals(b); }
    static boolean has(List<Factor> f, String code) { return f.stream().anyMatch(x -> x.code().equals(code)); }
    static int sum(List<Factor> f, Pillar p) { return f.stream().filter(x -> x.pillar() == p).mapToInt(Factor::points).sum(); }
}
