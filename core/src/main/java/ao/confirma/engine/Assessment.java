package ao.confirma.engine;

import java.util.List;

/** Resposta do motor v1.0 (spec §13). Pontos são regras explicáveis, não probabilidades. */
public record Assessment(
        String transactionId,
        Integer riskScore,            // null quando UNDETERMINED
        RiskLevel riskLevel,
        Recommendation recommendation,
        int senderScore, int transactionScore, int recipientScore,
        List<Factor> riskFactors,
        String precedenceRule,        // regra fixa aplicada, se houver
        List<String> missingSignals,  // data_quality: sinais desconhecidos
        String customerMessage,       // em português, para o canal do banco
        String policyVersion
) {
    public enum RiskLevel { LOW, MODERATE, HIGH, UNKNOWN }

    public enum Recommendation {
        ALLOW, WARN, REVIEW, UNDETERMINED;
        public boolean atLeast(Recommendation o) {
            if (this == UNDETERMINED || o == UNDETERMINED) return this == o;
            return ordinal() >= o.ordinal();
        }
    }

    public enum Pillar { SENDER, TRANSACTION, RECIPIENT }

    public record Factor(String code, Pillar pillar, int points, String description) { }
}
