package ao.confirma.motor;

import java.util.List;

/** Resposta da avaliação (RespostaAvaliacao no contrato OpenAPI). */
public record Resultado(
        Decisao decisao,
        int pontuacao,
        List<MotivoPontos> motivos,
        String regraFixaAplicada,
        String mensagemCliente,
        Integer pausaSegundos,
        String versaoModelo) {

    public record MotivoPontos(String codigo, int pontos) { }
}
