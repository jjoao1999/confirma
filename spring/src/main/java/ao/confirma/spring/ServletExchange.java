package ao.confirma.spring;

import ao.confirma.apiv1.ApiExchange;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/** Adaptador Servlet (Spring MVC / Tomcat) para o núcleo da API. */
final class ServletExchange implements ApiExchange {

    private final HttpServletRequest request;
    private final HttpServletResponse response;

    ServletExchange(HttpServletRequest request, HttpServletResponse response) {
        this.request = request;
        this.response = response;
    }

    @Override public String method() { return request.getMethod(); }
    @Override public String path() { return request.getRequestURI().substring(request.getContextPath().length()); }
    @Override public String rawQuery() { return request.getQueryString(); }
    @Override public String header(String name) { return request.getHeader(name); }
    @Override public byte[] body() throws IOException { return request.getInputStream().readAllBytes(); }
    @Override public void setHeader(String name, String value) { response.setHeader(name, value); }

    @Override
    public void respond(int status, byte[] body) throws IOException {
        response.setStatus(status);
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }
}
