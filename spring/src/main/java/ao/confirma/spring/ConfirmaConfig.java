package ao.confirma.spring;

import ao.confirma.apiv1.ConfirmaApiV1;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** O núcleo da API (motor, regras, Outbox) é o mesmo que passa os testes; o Spring só o liga ao HTTP. */
@Configuration
public class ConfirmaConfig {

    @Bean(destroyMethod = "stop")
    public ConfirmaApiV1 confirmaApi(@Value("${confirma.webhooks.kianda.url:}") String kiandaUrl,
                                     @Value("${confirma.webhooks.kianda.secret:}") String kiandaSecret) {
        ConfirmaApiV1 api = new ConfirmaApiV1(ConfirmaApiV1.sandboxClients(), Clock.systemDefaultZone());
        if (!kiandaUrl.isBlank() && !kiandaSecret.isBlank()) api.registerWebhook("KIANDA_BANK", kiandaUrl, kiandaSecret);
        return api;
    }
}
