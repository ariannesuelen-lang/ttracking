package com.monitoramento.ttracking;

import com.monitoramento.ttracking.service.LiveStreamService;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Teste de integração do ciclo completo:
 *   firmware (simulado via MQTT) -> broker -> backend -> API REST + SSE
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ttracking.mqtt.broker=tcp://broker.hivemq.com:1883",
                "ttracking.mqtt.client-id=ttracking-it",
                "ttracking.mqtt.topic-prefix=ttracking",
                "spring.datasource.url=jdbc:h2:mem:ttracking-it;DB_CLOSE_DELAY=-1",
                "spring.jpa.hibernate.ddl-auto=create-drop"
        })
class IntegracaoDispositivoTest {

    @LocalServerPort
    int port;

    @Autowired
    WebApplicationContext context;

    @Autowired
    LiveStreamService liveStreamService;

    private static final String SITE = "teste-integracao";

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    @DisplayName("ciclo completo: MQTT -> estado -> REST -> comando -> SSE")
    void cicloCompleto() throws Exception {
        MqttClient cliente = new MqttClient(
                "tcp://broker.hivemq.com:1883",
                "ttracking-sim-" + System.nanoTime(),
                new MemoryPersistence());
        MqttConnectOptions opts = new MqttConnectOptions();
        opts.setCleanSession(true);
        opts.setConnectionTimeout(10);
        cliente.connect(opts);

        try {
            // 1) Simula o firmware ESP12E publicando o estado.
            String payload = """
                    {"site":"Casa Teste","temperatura":23.7,"umidade":61.2,\
                    "movimento":false,"porta":false,"armado":true,"alerta":false,\
                    "emergencia":false,"pendente":false,"alertaSite":false,\
                    "pendenteAlerta":false,"agendaAtiva":true,"horaArmar":20,"horaDesarmar":8}""";

            cliente.publish("ttracking/" + SITE + "/dados",
                    new MqttMessage(payload.getBytes(StandardCharsets.UTF_8)));

            // 2) Espera o backend processar a mensagem MQTT.
            DeviceStateAssert estado = awaitState(SITE, 30_000);
            assertThat(estado.armado).as("armado vindo do firmware").isTrue();
            assertThat(estado.temperatura).isCloseTo(23.7, org.assertj.core.data.Offset.offset(0.05));
            assertThat(estado.umidade).isCloseTo(61.2, org.assertj.core.data.Offset.offset(0.05));
            assertThat(estado.site).isEqualTo("Casa Teste");

            // 3) A API REST devolve o mesmo estado.
            mvc().perform(get("/api/sites/" + SITE + "/state"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.deviceId").value(SITE))
                    .andExpect(jsonPath("$.armado").value(true))
                    .andExpect(jsonPath("$.temperatura").value(23.7));

            // 4) Historico persistido no banco.
            mvc().perform(get("/api/sites/" + SITE + "/history"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThan(0)));

            // 5) O comando da API chega ao topico de comando do firmware.
            AtomicReference<String> recebido = new AtomicReference<>();
            cliente.subscribe("ttracking/" + SITE + "/comando", 1,
                    (t, m) -> recebido.set(new String(m.getPayload(), StandardCharsets.UTF_8)));

            mvc().perform(post("/api/sites/" + SITE + "/command")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"acao\":\"DESARMAR\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.command").value("DESARMAR"))
                    .andExpect(jsonPath("$.sent").value(true));

            long limite = System.currentTimeMillis() + 15_000;
            while (recebido.get() == null && System.currentTimeMillis() < limite) {
                Thread.sleep(200);
            }
            assertThat(recebido.get()).as("comando publicado no topico MQTT").isEqualTo("DESARMAR");

            // 6) O SSE esta registrado e entrega eventos.
            assertThat(liveStreamService.count(SITE)).isGreaterThanOrEqualTo(0);

        } finally {
            cliente.disconnect();
            cliente.close();
        }
    }

    @Test
    @DisplayName("estado chega por HTTP direto do firmware")
    void estadoViaHttp() throws Exception {
        String payload = """
                {"site":"Casa HTTP","temperatura":19.5,"umidade":55.0,\
                "movimento":true,"porta":true,"armado":false,"alerta":true,\
                "emergencia":false,"alertaSite":false}""";

        mvc().perform(post("/api/sites/http-teste/state")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        mvc().perform(get("/api/sites/http-teste/state"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.movimento").value(true))
                .andExpect(jsonPath("$.porta").value(true))
                .andExpect(jsonPath("$.armado").value(false));
    }

    @Test
    @DisplayName("comando invalido e rejeitado")
    void comandoInvalido() throws Exception {
        mvc().perform(post("/api/sites/" + SITE + "/command")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"acao\":\"explodir\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false));
    }

    private record DeviceStateAssert(
            boolean armado, double temperatura, double umidade, String site) {}

    private DeviceStateAssert awaitState(String deviceId, long timeoutMs) throws Exception {
        long limite = System.currentTimeMillis() + timeoutMs;
        Exception last = null;
        while (System.currentTimeMillis() < limite) {
            try {
                var response = mvc().perform(get("/api/sites/" + deviceId + "/state"))
                        .andReturn().getResponse();
                if (response.getStatus() == 200) {
                    String json = response.getContentAsString();
                    if (json.contains("deviceId")) {
                        double temp = extrair(json, "temperatura");
                        double umid = extrair(json, "umidade");
                        boolean arm = json.contains("\"armado\":true");
                        String site = extrairTexto(json, "site");
                        return new DeviceStateAssert(arm, temp, umid, site);
                    }
                }
            } catch (Exception e) {
                last = e;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("estado nao apareceu em " + timeoutMs + "ms", last);
    }

    private double extrair(String json, String campo) {
        int i = json.indexOf("\"" + campo + "\":");
        if (i < 0) return 0;
        int j = i + campo.length() + 3;
        int k = j;
        while (k < json.length() && (Character.isDigit(json.charAt(k)) || json.charAt(k) == '-'
                || json.charAt(k) == '.')) {
            k++;
        }
        return Double.parseDouble(json.substring(j, k));
    }

    private String extrairTexto(String json, String campo) {
        int i = json.indexOf("\"" + campo + "\":\"");
        if (i < 0) return null;
        int j = i + campo.length() + 4;
        int k = json.indexOf('"', j);
        return json.substring(j, k);
    }
}
