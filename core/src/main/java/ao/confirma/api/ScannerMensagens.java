package ao.confirma.api;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scanner de mensagens e links (módulo 2), regras da v0, antes de qualquer modelo de IA.
 * O texto é analisado em memória e não é guardado.
 */
public final class ScannerMensagens {

    /** Domínios oficiais conhecidos na demo. O do Kianda Bank é fictício. */
    static final Set<String> OFICIAIS = Set.of("emis.ao", "emis.co.ao", "bna.ao", "kianda-bank.example");

    private static final Pattern LINK = Pattern.compile(
            "(?:https?://)?(?:www\\.)?([a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.(?:ao|com|net|org|xyz|top|site|online|info|link|app|example|io|me|cc))(?:[/?#][^\\s]*)?");
    private static final Pattern CODIGO = Pattern.compile("\\b(codigo|pin|senha|palavra-passe|otp|coordenadas)\\b");
    private static final Pattern URGENCIA = Pattern.compile("(urgente|imediatamente|\\bhoje\\b|bloquead|suspens|expira|ultimas? horas?|agora mesmo)");
    private static final Pattern ATUALIZACAO = Pattern.compile("(atuali[sz]|actuali[sz]|update|nova versao|instal)");
    private static final Pattern PREMIO = Pattern.compile("(premio|ganhou|sorteio|credito aprovado|emprestimo|bonus)");
    private static final Pattern APOIO = Pattern.compile("(apoio|suporte|atendimento|assistencia).{0,40}(\\+?244)?\\s?9\\d{2}\\s?\\d{3}\\s?\\d{3}");

    private final RedeDenuncias rede;

    public ScannerMensagens(RedeDenuncias rede) { this.rede = rede; }

    public record Resultado(String risco, List<String> motivos, String mensagemCliente) { }

    public Resultado analisar(String textoOriginal) {
        String t = normaliza(textoOriginal);
        List<String> motivos = new ArrayList<>();

        boolean temLink = false;
        Matcher m = LINK.matcher(t);
        while (m.find()) {
            String dominio = m.group(1);
            temLink = true;
            boolean oficial = OFICIAIS.stream().anyMatch(o -> dominio.equals(o) || dominio.endsWith("." + o));
            if (!oficial && !motivos.contains("LINK_NAO_OFICIAL")) motivos.add("LINK_NAO_OFICIAL");
            if (rede.dominioDenunciado(dominio) && !motivos.contains("DOMINIO_DENUNCIADO")) motivos.add("DOMINIO_DENUNCIADO");
        }
        if (CODIGO.matcher(t).find()) motivos.add("PEDIDO_CODIGO");
        if (URGENCIA.matcher(t).find()) motivos.add("URGENCIA");
        if (ATUALIZACAO.matcher(t).find()) motivos.add("PEDIDO_ATUALIZACAO_APP");
        if (PREMIO.matcher(t).find()) motivos.add("PREMIO_OU_CREDITO");
        if (APOIO.matcher(t).find()) motivos.add("CONTACTO_APOIO_NAO_OFICIAL");

        boolean alto = motivos.contains("DOMINIO_DENUNCIADO")
                || motivos.size() >= 3
                || (motivos.contains("PEDIDO_ATUALIZACAO_APP") && temLink)
                || (motivos.contains("PEDIDO_CODIGO") && (motivos.contains("URGENCIA") || temLink));
        String risco = alto ? "ALTO" : motivos.isEmpty() ? "BAIXO" : "MEDIO";
        return new Resultado(risco, List.copyOf(motivos), mensagem(risco, motivos));
    }

    static String mensagem(String risco, List<String> motivos) {
        if (risco.equals("BAIXO")) return "Não encontrámos sinais de burla nesta mensagem. Na dúvida, contacte o banco pelos canais oficiais.";
        if (motivos.contains("PEDIDO_ATUALIZACAO_APP"))
            return "O Multicaixa Express e o seu banco nunca pedem atualização por mensagem. Atualize só na Play Store ou na App Store.";
        if (motivos.contains("PEDIDO_CODIGO"))
            return "Nunca partilhe códigos, PIN ou senhas. O seu banco nunca os pede por mensagem ou chamada.";
        if (motivos.contains("DOMINIO_DENUNCIADO") || motivos.contains("LINK_NAO_OFICIAL"))
            return "Este link não é de um site oficial. Não o abra nem preencha dados.";
        return "Esta mensagem tem sinais de burla. Confirme com o banco pelos canais oficiais antes de agir.";
    }

    static String normaliza(String s) {
        String sem = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return sem.toLowerCase(Locale.ROOT);
    }
}
