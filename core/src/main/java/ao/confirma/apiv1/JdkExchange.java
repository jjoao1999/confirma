package ao.confirma.apiv1;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;

/** Adaptador do servidor HTTP do JDK. */
final class JdkExchange implements ApiExchange {
    private final HttpExchange ex;
    JdkExchange(HttpExchange ex) { this.ex = ex; }
    public String method() { return ex.getRequestMethod(); }
    public String path() { return ex.getRequestURI().getPath(); }
    public String rawQuery() { return ex.getRequestURI().getRawQuery(); }
    public String header(String name) { return ex.getRequestHeaders().getFirst(name); }
    public byte[] body() throws IOException { return ex.getRequestBody().readAllBytes(); }
    public void setHeader(String name, String value) { ex.getResponseHeaders().set(name, value); }
    public void respond(int status, byte[] body) throws IOException {
        ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }
    public void close() { ex.close(); }
}
