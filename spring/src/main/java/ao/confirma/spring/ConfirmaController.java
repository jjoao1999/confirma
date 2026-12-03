package ao.confirma.spring;

import ao.confirma.apiv1.ConfirmaApiV1;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** Todas as rotas /v1/** seguem para o núcleo da API, que valida, autentica, avalia e responde. */
@RestController
public class ConfirmaController {

    private final ConfirmaApiV1 api;

    public ConfirmaController(ConfirmaApiV1 api) {
        this.api = api;
    }

    @RequestMapping("/v1/**")
    public void handle(HttpServletRequest request, HttpServletResponse response) throws IOException {
        api.handle(new ServletExchange(request, response));
    }
}
