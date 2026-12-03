package ao.confirma.engine;

/**
 * Sinais de uma operação, segundo a Risk Engine Specification v1.0.
 * Regra RN-009: um sinal ausente (null) significa DESCONHECIDO, nunca "não".
 * Dados FICTÍCIOS (sandbox Kianda Bank).
 */
public record Signals(
        String transactionId,
        TransactionType type,
        Double amount,                 // Kz; essencial
        Double habitualAmount,         // média do cliente; null = sem histórico (não é risco por si só)
        Boolean newDeviceOrCredentials,// SI-004/SI-003: dispositivo ou credenciais alterados há < 24 h
        Boolean atypicalFrequency,     // SI-002
        Boolean inCall,                // SDK: cliente em chamada (alerta em chamada, módulo 7)
        Boolean remoteAccess,          // SDK: app de acesso remoto ativa
        Boolean screenOverlay,         // SDK: ecrã sobreposto à app do banco
        Boolean sideloadedApp,         // SDK: app fora da loja oficial
        Boolean requestedByThirdParty, // TI-001: pedido de pagamento iniciado por terceiro
        Boolean nearlyEmptiesAccount,  // TI-003: >= 80% do saldo
        Boolean atypicalHour,          // TI-004: 00h–05h
        Boolean knownRecipient,        // RI-001; essencial
        RecipientStatus recipientStatus,
        Integer corroboratedReports,   // RI-002: denúncias corroboradas
        Boolean receivingSpike,        // RI-004: aumento súbito de recebimentos de pessoas novas
        Boolean merchantProfile,       // destinatário com perfil de comerciante conhecido
        Integer linkedAppReports       // denúncias feitas no botão da app, ligadas a um pagamento real, nas últimas 72 h
) {
    public enum TransactionType { TRANSFER, PAYMENT_REQUEST, CARDLESS_WITHDRAWAL }

    /** Estados da Recipient Intelligence (spec §06). */
    public enum RecipientStatus { NO_KNOWN_INDICATORS, FLAGGED, UNDER_INVESTIGATION, CONFIRMED_INCIDENT, DISMISSED }

    public static Builder builder(String id) { return new Builder(id); }

    /** Construtor com nomes, para testes e simulação legíveis. */
    public static final class Builder {
        private final String id;
        private TransactionType type = TransactionType.TRANSFER;
        private Double amount, habitualAmount;
        private Boolean newDev, freq, call, remote, overlay, sideload, third, empties, hour, known, spike, merchant;
        private RecipientStatus status;
        private Integer reports, appReports;
        Builder(String id) { this.id = id; }
        public Builder type(TransactionType t) { type = t; return this; }
        public Builder amount(Double a) { amount = a; return this; }
        public Builder habitualAmount(Double a) { habitualAmount = a; return this; }
        public Builder newDeviceOrCredentials(Boolean b) { newDev = b; return this; }
        public Builder atypicalFrequency(Boolean b) { freq = b; return this; }
        public Builder inCall(Boolean b) { call = b; return this; }
        public Builder remoteAccess(Boolean b) { remote = b; return this; }
        public Builder screenOverlay(Boolean b) { overlay = b; return this; }
        public Builder sideloadedApp(Boolean b) { sideload = b; return this; }
        public Builder requestedByThirdParty(Boolean b) { third = b; return this; }
        public Builder nearlyEmptiesAccount(Boolean b) { empties = b; return this; }
        public Builder atypicalHour(Boolean b) { hour = b; return this; }
        public Builder knownRecipient(Boolean b) { known = b; return this; }
        public Builder recipientStatus(RecipientStatus s) { status = s; return this; }
        public Builder corroboratedReports(Integer n) { reports = n; return this; }
        public Builder receivingSpike(Boolean b) { spike = b; return this; }
        public Builder merchantProfile(Boolean b) { merchant = b; return this; }
        public Builder linkedAppReports(Integer n) { appReports = n; return this; }
        public Signals build() {
            return new Signals(id, type, amount, habitualAmount, newDev, freq, call, remote, overlay, sideload,
                    third, empties, hour, known, status, reports, spike, merchant, appReports);
        }
    }
}
