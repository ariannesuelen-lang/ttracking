package com.monitoramento.ttracking.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.monitoramento.ttracking.config.MqttProperties;
import com.monitoramento.ttracking.model.DeviceState;
import com.monitoramento.ttracking.model.SecurityEvent;
import com.monitoramento.ttracking.repository.SecurityEventRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Ponte entre o firmware ESP12E (topicos MQTT) e o backend.
 *
 * Tópicos (prefixo padrao "ttracking"):
 *   ttracking/{site}/dados    -> payload JSON com o estado do sistema (retained)
 *   ttracking/{site}/status   -> "online" / "offline" (retained)
 *   ttracking/{site}/eventos  -> log de eventos do firmware
 *   ttracking/{site}/comando  -> ARMAR | DESARMAR | ALERTA | ALERTA_OFF (backend -> firmware)
 */
@Service
public class MqttBridgeService {

    private static final Logger log = LoggerFactory.getLogger(MqttBridgeService.class);

    private final MqttProperties properties;
    private final DeviceStateService deviceStateService;
    private final TelemetryService telemetryService;
    private final SecurityEventRepository eventRepository;
    private final LiveStreamService liveStreamService;
    private final ObjectMapper mapper;

    private MqttClient client;
    private volatile boolean connected = false;

    public MqttBridgeService(
            MqttProperties properties,
            DeviceStateService deviceStateService,
            TelemetryService telemetryService,
            SecurityEventRepository eventRepository,
            LiveStreamService liveStreamService,
            ObjectMapper mapper) {
        this.properties = properties;
        this.deviceStateService = deviceStateService;
        this.telemetryService = telemetryService;
        this.eventRepository = eventRepository;
        this.liveStreamService = liveStreamService;
        this.mapper = mapper;
    }

    @PostConstruct
    public void start() {
        if (!properties.isEnabled()) {
            log.info("Ponte MQTT desabilitada (ttracking.mqtt.enabled=false)");
            return;
        }
        try {
            client = new MqttClient(
                    properties.getBroker(),
                    properties.getClientId() + "-" + Long.toHexString(System.nanoTime()),
                    new MemoryPersistence());

            MqttConnectOptions options = new MqttConnectOptions();
            options.setAutomaticReconnect(true);
            options.setCleanSession(false);
            options.setConnectionTimeout(10);
            options.setKeepAliveInterval(30);
            if (!properties.getUsername().isBlank()) {
                options.setUserName(properties.getUsername());
                options.setPassword(properties.getPassword().toCharArray());
            }

            client.setCallback(new BridgeCallback());
            client.connect(options);
            subscribeAll();
            connected = true;
            log.info("Ponte MQTT conectada em {}", properties.getBroker());
        } catch (MqttException e) {
            log.warn("Nao foi possivel conectar no broker MQTT {}: {}", properties.getBroker(), e.getMessage());
        }
    }

    private void subscribeAll() throws MqttException {
        String p = properties.getTopicPrefix();
        client.subscribe(p + "/+/dados", properties.getQos());
        client.subscribe(p + "/+/status", properties.getQos());
        client.subscribe(p + "/+/eventos", properties.getQos());
        log.info("Assinado em {}/+/dados, {}/+/status, {}/+/eventos", p, p, p);
    }

    /**
     * Publica um comando para o firmware. Retorna false se o MQTT estiver fora.
     */
    public boolean sendCommand(String site, String command) {
        if (client == null || !client.isConnected()) {
            log.warn("Comando '{}' para '{}' descartado: MQTT desconectado", command, site);
            return false;
        }
        try {
            MqttMessage message = new MqttMessage(command.getBytes(StandardCharsets.UTF_8));
            message.setQos(properties.getQos());
            message.setRetained(false);
            client.publish(properties.topicComando(site), message);
            log.info("Comando '{}' publicado para {}", command, site);
            return true;
        } catch (MqttException e) {
            log.warn("Falha ao publicar comando para {}: {}", site, e.getMessage());
            return false;
        }
    }

    public boolean isConnected() {
        return connected && client != null && client.isConnected();
    }

    public String broker() {
        return properties.getBroker();
    }

    @PreDestroy
    public void stop() {
        if (client != null) {
            try {
                if (client.isConnected()) {
                    client.disconnect();
                }
                client.close();
            } catch (MqttException ignored) {
                // encerramento best-effort
            }
        }
    }

    private final class BridgeCallback implements MqttCallbackExtended {

        @Override
        public void connectComplete(boolean reconnect, String serverURI) {
            connected = true;
            log.info("MQTT conectado (reconnect={}) em {}", reconnect, serverURI);
            try {
                subscribeAll();
            } catch (MqttException e) {
                log.warn("Falha ao assinar topicos: {}", e.getMessage());
            }
        }

        @Override
        public void connectionLost(Throwable cause) {
            connected = false;
            log.warn("MQTT desconectado: {}", cause != null ? cause.getMessage() : "motivo desconhecido");
        }

        @Override
        public void messageArrived(String topic, MqttMessage message) {
            String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
            try {
                handle(topic, payload);
            } catch (Exception e) {
                log.warn("Erro ao tratar topico {}: {}", topic, e.getMessage());
            }
        }

        @Override
        public void deliveryComplete(IMqttDeliveryToken token) {
            // sem acao
        }
    }

    private void handle(String topic, String payload) {
        String prefix = properties.getTopicPrefix() + "/";
        if (!topic.startsWith(prefix)) {
            return;
        }
        String[] parts = topic.substring(prefix.length()).split("/");
        if (parts.length < 2) {
            return;
        }
        String site = parts[0];
        String kind = parts[1];

        switch (kind) {
            case "dados" -> handleDados(site, payload);
            case "status" -> handleStatus(site, payload);
            case "eventos" -> handleEventos(site, payload);
            default -> log.debug("Topico ignorado: {}", topic);
        }
    }

    private void handleDados(String site, String payload) {
        JsonNode node;
        try {
            node = mapper.readTree(payload);
        } catch (Exception e) {
            log.warn("Payload de dados invalido em {}: {}", site, payload);
            return;
        }

        DeviceState state = new DeviceState(site, node.path("site").asText(site));
        state.setArmed(node.path("armado").asBoolean(false));
        state.setAlert(node.path("alerta").asBoolean(false));
        state.setSiteAlert(node.path("alertaSite").asBoolean(false));
        state.setEmergency(node.path("emergencia").asBoolean(false));
        state.setMotion(node.path("movimento").asBoolean(false));
        state.setDoorOpen(node.path("porta").asBoolean(false));
        state.setTemperature(node.path("temperatura").asDouble(0));
        state.setHumidity(node.path("umidade").asDouble(0));
        state.setOnline(true);

        DeviceState saved = deviceStateService.update(site, state);
        liveStreamService.publish(site, "state", com.monitoramento.ttracking.dto.DeviceSnapshot.from(saved));

        // Persiste historico + detecta eventos usando o mesmo caminho do endpoint REST.
        telemetryService.ingestFromDevice(site,
                node.path("movimento").asBoolean(false),
                node.path("porta").asBoolean(false),
                node.path("emergencia").asBoolean(false),
                node.path("temperatura").asDouble(0),
                node.path("umidade").asDouble(0));
    }

    private void handleStatus(String site, String payload) {
        boolean online = !"offline".equalsIgnoreCase(payload.trim());
        Optional<DeviceState> existing = Optional.ofNullable(deviceStateService.find(site));
        deviceStateService.setOnline(site, online);
        if (existing.isPresent()) {
            liveStreamService.publish(site, "state",
                    com.monitoramento.ttracking.dto.DeviceSnapshot.from(deviceStateService.find(site)));
        }
        log.info("Site {} esta {}", site, online ? "online" : "offline");
    }

    private void handleEventos(String site, String payload) {
        SecurityEvent event = new SecurityEvent(site, "DEVICE_EVENT", "INFO", payload);
        eventRepository.save(event);
        liveStreamService.publish(site, "event", Map.of(
                "h", Instant.now().toString(),
                "t", payload));
    }
}
