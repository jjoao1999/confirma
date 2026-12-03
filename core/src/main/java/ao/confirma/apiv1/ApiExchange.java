package ao.confirma.apiv1;

import java.io.IOException;

/**
 * Um pedido HTTP e a sua resposta, sem depender de framework. O mesmo núcleo da API corre sobre o servidor do JDK
 * (sandbox e testes) e sobre o Spring Boot (ConfirmaController), sem mudar uma linha da lógica.
 */
public interface ApiExchange {
    String method();
    String path();
    String rawQuery();
    String header(String name);
    byte[] body() throws IOException;
    void setHeader(String name, String value);
    void respond(int status, byte[] body) throws IOException;
    default void close() { }
}
