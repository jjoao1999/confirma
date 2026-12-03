package ao.confirma.spring;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

/** O mesmo comportamento da sandbox, agora servido pelo Spring Boot (Tomcat). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConfirmaSpringTest {

    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();

    HttpResponse<String> call(String method, String path, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1" + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static final String TX_000841 = """
        {"transaction_id":"TX-000841","transaction_revision":1,"sender_id":"ACC-001","recipient_id":"ACC-2048","amount":250000,
         "currency":"AOA","channel":"MOBILE_BANKING","transaction_type":"TRANSFER","initiation_type":"CUSTOMER_INITIATED",
         "timestamp":"2026-12-01T09:30:00+01:00","context":{"device_reference":"DEV-001","balance_ratio":0.9,
         "device_signals":{"in_call":false,"remote_access":false,"screen_overlay":false,"sideloaded_app":false}}}""";

    @Test void health() throws Exception {
        var r = call("GET", "/health", null, null);
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("\"AVAILABLE\""));
    }

    @Test void exemploDaEspecificacaoDa65Review() throws Exception {
        var r = call("POST", "/risk/evaluate", "sandbox-kianda", TX_000841);
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("\"risk_score\":65"));
        assertTrue(r.body().contains("\"recommendation\":\"REVIEW\""));
    }

    @Test void semTokenDa401() throws Exception {
        assertEquals(401, call("POST", "/risk/evaluate", null, TX_000841).statusCode());
    }

    @Test void montanteNegativoDa422() throws Exception {
        var r = call("POST", "/risk/evaluate", "sandbox-kianda", TX_000841.replace("TX-000841", "TX-NEG").replace("250000", "-1"));
        assertEquals(422, r.statusCode());
        assertTrue(r.body().contains("INVALID_TRANSACTION_AMOUNT"));
    }

    @Test void consoleRespeitaFuncoes() throws Exception {
        assertEquals(200, call("GET", "/console/overview", "console-analista", null).statusCode());
        assertEquals(403, call("POST", "/console/cases", "console-auditor", "{\"recipient_id\":\"ACC-2048\"}").statusCode());
        var caso = call("POST", "/console/cases", "console-analista", "{\"recipient_id\":\"ACC-2048\"}");
        assertEquals(201, caso.statusCode());
        String id = caso.body().replaceAll(".*\"case_id\":\"([^\"]+)\".*", "$1");
        assertEquals(200, call("PATCH", "/console/cases/" + id, "console-analista", "{\"status\":\"IN_INVESTIGATION\"}").statusCode());
    }
}
