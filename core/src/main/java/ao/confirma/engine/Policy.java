package ao.confirma.engine;

import java.util.*;

/**
 * Política de risco versionada: o que um gestor de risco pode afinar sem mexer em código.
 *
 * Fica de FORA da política, de propósito (guardrails): as regras de precedência. Acesso remoto vai sempre a
 * revisão e um incidente confirmado nunca passa em silêncio, seja qual for a versão aprovada.
 *
 * Campos nulos herdam o comportamento base do motor (STRICT_DEVICE_RULE e MERCHANT_AMOUNT_EXEMPT), para que a
 * política 1.0-sandbox seja exatamente o motor v1.0.
 */
public record Policy(String version, int warnMin, int reviewMin, Boolean strictDevice, Boolean merchantExempt,
                     Map<String, Integer> weights) {

    /** Pesos da Risk Engine Spec v1.0. */
    public static final Map<String, Integer> BASE_WEIGHTS = Map.ofEntries(
            Map.entry("UNUSUAL_SENDER_BEHAVIOR", 15), Map.entry("RECENT_ACCESS_CHANGE", 20),
            Map.entry("ATYPICAL_FREQUENCY", 10), Map.entry("CUSTOMER_IN_CALL", 10), Map.entry("DEVICE_COMPROMISED", 35),
            Map.entry("THIRD_PARTY_PAYMENT_REQUEST", 15), Map.entry("UNUSUAL_TRANSACTION_PATTERN", 10),
            Map.entry("ATYPICAL_HOUR", 5), Map.entry("NEW_RECIPIENT", 5), Map.entry("RELEVANT_CONFIRMED_INCIDENT", 20),
            Map.entry("RECIPIENT_UNDER_INVESTIGATION", 10), Map.entry("CORROBORATED_FRAUD_REPORTS", 15),
            Map.entry("RECEIVING_SPIKE", 10),
            Map.entry("LINKED_APP_REPORT", 0));   // v1.4: desligado na base; liga-se por política aprovada

    public static final Policy BASE = new Policy(RiskEngine.POLICY_VERSION, 30, 60, null, null, Map.of());

    public Policy {
        weights = Map.copyOf(weights == null ? Map.of() : weights);
    }

    public int weight(String code) { return weights.getOrDefault(code, BASE_WEIGHTS.get(code)); }
    public boolean strictDeviceRule() { return strictDevice != null ? strictDevice : RiskEngine.STRICT_DEVICE_RULE; }
    public boolean merchantAmountExempt() { return merchantExempt != null ? merchantExempt : RiskEngine.MERCHANT_AMOUNT_EXEMPT; }

    /** Limites de segurança de uma proposta. Devolve a lista de problemas (vazia = válida). */
    public List<String> validate() {
        List<String> p = new ArrayList<>();
        if (warnMin < 10 || warnMin > 50) p.add("warn_min deve estar entre 10 e 50.");
        if (reviewMin < warnMin + 10 || reviewMin > 90) p.add("review_min deve ficar entre warn_min + 10 e 90.");
        for (var e : weights.entrySet()) {
            if (!BASE_WEIGHTS.containsKey(e.getKey())) p.add("Fator desconhecido: " + e.getKey() + ".");
            else if (e.getKey().equals("LINKED_APP_REPORT") && e.getValue() > 15) p.add("LINKED_APP_REPORT vai no máximo a 15: uma denúncia sozinha não pode levar a revisão.");
            else if (e.getValue() < 0 || e.getValue() > 40) p.add("Peso de " + e.getKey() + " deve estar entre 0 e 40.");
        }
        return p;
    }

    /** O que muda em relação a outra política (para a proposta e para o registo de auditoria). */
    public Map<String, Object> diff(Policy o) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (warnMin != o.warnMin) d.put("warn_min", List.of(o.warnMin, warnMin));
        if (reviewMin != o.reviewMin) d.put("review_min", List.of(o.reviewMin, reviewMin));
        if (strictDeviceRule() != o.strictDeviceRule()) d.put("strict_device", List.of(o.strictDeviceRule(), strictDeviceRule()));
        if (merchantAmountExempt() != o.merchantAmountExempt()) d.put("merchant_exempt", List.of(o.merchantAmountExempt(), merchantAmountExempt()));
        for (String k : new TreeSet<>(BASE_WEIGHTS.keySet()))
            if (weight(k) != o.weight(k)) d.put("weight." + k, List.of(o.weight(k), weight(k)));
        return d;
    }
}
