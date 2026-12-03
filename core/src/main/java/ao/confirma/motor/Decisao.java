package ao.confirma.motor;

/** Decisões por ordem de força. AVISAR (aviso sem pausa) entrou na calibração v0.3. */
public enum Decisao {
    PERMITIR, AVISAR, PAUSAR, CONFIRMAR, BLOQUEAR;

    /** Limiares da v0.1: 0–29, 30–59, 60–79, 80–100 (sem avisos). */
    public static Decisao daPontuacao(int pontos) {
        return Config.V01.daPontuacao(pontos);
    }

    public Decisao maisForte(Decisao outra) {
        return this.ordinal() >= outra.ordinal() ? this : outra;
    }

    public boolean peloMenos(Decisao outra) {
        return this.ordinal() >= outra.ordinal();
    }
}
