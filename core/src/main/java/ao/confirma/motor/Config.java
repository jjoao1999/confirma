package ao.confirma.motor;

/**
 * Configuração de uma versão do motor. Só os parâmetros que a calibração mexe;
 * os restantes pontos ficam iguais aos da v0.1 (separador "API — Lógica").
 *
 * @param pontosBeneficiarioNovo     pontos do sinal "beneficiário novo"
 * @param pontosEmChamada            pontos do sinal "cliente em chamada"
 * @param regraTerceiroSoSeNovo      a regra fixa de autorização por terceiro só se aplica a quem o cliente nunca pagou
 * @param campanhaSoComSinalForte    "campanha ativa" só conta se houver outro sinal de 20 pontos ou mais
 * @param limiarAviso                a partir daqui: AVISAR (aviso sem pausa)
 * @param limiarPausa                a partir daqui: PAUSAR (se igual a limiarAviso, não há avisos)
 */
public record Config(String nome, int pontosBeneficiarioNovo, int pontosEmChamada, boolean regraTerceiroSoSeNovo,
                     boolean campanhaSoComSinalForte, int limiarAviso, int limiarPausa) {

    public static final Config V01 = new Config("regras-v0.1", 15, 20, false, false, 30, 30);
    public static final Config V02 = new Config("regras-v0.2", 15, 20, true, false, 30, 30);
    /** Ideia A: aviso leve, sem pausa, entre 30 e 39 pontos. */
    public static final Config V03A = new Config("v0.3a-aviso-leve", 15, 20, true, false, 30, 40);
    /** Ideia B: menos peso para beneficiário novo e cliente em chamada. */
    public static final Config V03B = new Config("v0.3b-pesos", 10, 15, true, false, 30, 30);
    /** Ideia C: campanha ativa só com outro sinal forte. */
    public static final Config V03C = new Config("v0.3c-campanha", 15, 20, true, true, 30, 30);
    /** A + B + C. */
    public static final Config V03 = new Config("v0.3-combinada", 10, 15, true, true, 30, 40);

    /** Afinação do limiar de pausa da versão combinada (só com o conjunto de calibração). */
    public static final Config V03_P45 = new Config("v0.3-pausa-45", 10, 15, true, true, 30, 45);
    public static final Config V03_P50 = new Config("v0.3-pausa-50", 10, 15, true, true, 30, 50);
    /** Aviso leve com os pesos originais e pausa a partir de 45. */
    public static final Config V03A_P45 = new Config("v0.3a-pausa-45", 15, 20, true, true, 30, 45);

    public static final Config[] TODAS = {V01, V02, V03A, V03B, V03C, V03, V03_P45, V03_P50, V03A_P45};

    public static Config porNome(String nome) {
        for (Config c : TODAS) if (c.nome().equals(nome)) return c;
        throw new IllegalArgumentException("Versão desconhecida: " + nome);
    }

    public Decisao daPontuacao(int pontos) {
        if (pontos >= 80) return Decisao.BLOQUEAR;
        if (pontos >= 60) return Decisao.CONFIRMAR;
        if (pontos >= limiarPausa) return Decisao.PAUSAR;
        if (pontos >= limiarAviso) return Decisao.AVISAR;
        return Decisao.PERMITIR;
    }
}
