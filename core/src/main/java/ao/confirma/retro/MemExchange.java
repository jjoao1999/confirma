package ao.confirma.retro;

import ao.confirma.apiv1.ApiExchange;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pedido em memória: corre o núcleo da API sem rede (avaliação retrospetiva, testes, modo sombra offline). */
public final class MemExchange implements ApiExchange {
    private final String method, path, query; private final byte[] body;
    private final Map<String, String> headers = new HashMap<>();
    public int status; public String response;
    public final Map<String, String> responseHeaders = new HashMap<>();

    public MemExchange(String method, String pathAndQuery, String body, String... headerPairs) {
        int q = pathAndQuery.indexOf('?');
        this.method = method;
        this.path = q < 0 ? pathAndQuery : pathAndQuery.substring(0, q);
        this.query = q < 0 ? null : pathAndQuery.substring(q + 1);
        this.body = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i + 1 < headerPairs.length; i += 2) headers.put(headerPairs[i].toLowerCase(), headerPairs[i + 1]);
    }
    public String method() { return method; }
    public String path() { return path; }
    public String rawQuery() { return query; }
    public String header(String n) { return headers.get(n.toLowerCase()); }
    public byte[] body() { return body; }
    public void setHeader(String n, String v) { responseHeaders.put(n, v); }
    public void respond(int s, byte[] b) { status = s; response = new String(b, StandardCharsets.UTF_8); }
}
