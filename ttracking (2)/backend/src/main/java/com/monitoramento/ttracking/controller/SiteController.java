package com.monitoramento.ttracking.controller;

import com.monitoramento.ttracking.dto.DeviceSnapshot;
import com.monitoramento.ttracking.model.DeviceState;
import com.monitoramento.ttracking.model.SecurityEvent;
import com.monitoramento.ttracking.model.SensorReading;
import com.monitoramento.ttracking.repository.SecurityEventRepository;
import com.monitoramento.ttracking.service.DeviceStateService;
import com.monitoramento.ttracking.service.LiveStreamService;
import com.monitoramento.ttracking.service.MqttBridgeService;
import com.monitoramento.ttracking.service.TelemetryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API unificada consumida pelo PWA (app de celular) e pelo site.
 *
 *   GET  /api/sites                     -> lista de locais conhecidos
 *   GET  /api/sites/{id}/state          -> estado atual
 *   POST /api/sites/{id}/state          -> recebe estado direto do firmware (HTTP)
 *   GET  /api/sites/{id}/history        -> historico de leituras
 *   GET  /api/sites/{id}/events         -> eventos de seguranca
 *   GET  /api/sites/{id}/stream         -> SSE (tempo real)
 *   POST /api/sites/{id}/command        -> ARMAR | DESARMAR | ALERTA | ALERTA_OFF
 *   GET  /api/health                    -> diagnostico
 */
@CrossOrigin(origins = "*")
@RestController
@RequestMapping("/api")
public class SiteController {

    private final DeviceStateService deviceStateService;
    private final TelemetryService telemetryService;
    private final SecurityEventRepository eventRepository;
    private final MqttBridgeService mqttBridgeService;
    private final LiveStreamService liveStreamService;
    private final ObjectMapper mapper;

    public SiteController(
            DeviceStateService deviceStateService,
            TelemetryService telemetryService,
            SecurityEventRepository eventRepository,
            MqttBridgeService mqttBridgeService,
            LiveStreamService liveStreamService,
            ObjectMapper mapper) {

        this.deviceStateService = deviceStateService;
        this.telemetryService = telemetryService;
        this.eventRepository = eventRepository;
        this.mqttBridgeService = mqttBridgeService;
        this.liveStreamService = liveStreamService;
        this.mapper = mapper;
    }

    @GetMapping("/sites")
    public List<Map<String, Object>> sites() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DeviceState state : deviceStateService.findAll()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("deviceId", state.getDeviceId());
            item.put("site", state.getSite());
            item.put("online", state.isOnline());
            item.put("armado", state.isArmed());
            item.put("alerta", state.isAlert());
            item.put("lastSeen", state.getLastSeen() != null ? state.getLastSeen().toString() : null);
            out.add(item);
        }
        return out;
    }

    @GetMapping("/sites/{deviceId}/state")
    public ResponseEntity<?> state(@PathVariable String deviceId) {
        DeviceState state = deviceStateService.find(deviceId);
        if (state == null) {
            return ResponseEntity.status(404).body(Map.of(
                    "ok", false,
                    "msg", "Local desconhecido: " + deviceId));
        }
        return ResponseEntity.ok(DeviceSnapshot.from(state));
    }

    /**
     * O firmware ESP12E pode enviar o estado direto por HTTP (além do MQTT).
     * Aceita o mesmo JSON publicado no topico MQTT.
     */
    @PostMapping("/sites/{deviceId}/state")
    public ResponseEntity<?> receberEstado(
            @PathVariable String deviceId,
            @RequestBody String corpo) {

        JsonNode node;
        try {
            node = mapper.readTree(corpo);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "ok", false,
                    "msg", "JSON invalido"));
        }

        DeviceState state = new DeviceState(deviceId, node.path("site").asText(deviceId));
        state.setArmed(node.path("armado").asBoolean(false));
        state.setAlert(node.path("alerta").asBoolean(false));
        state.setSiteAlert(node.path("alertaSite").asBoolean(false));
        state.setEmergency(node.path("emergencia").asBoolean(false));
        state.setMotion(node.path("movimento").asBoolean(false));
        state.setDoorOpen(node.path("porta").asBoolean(false));
        state.setTemperature(node.path("temperatura").asDouble(0));
        state.setHumidity(node.path("umidade").asDouble(0));
        state.setOnline(true);

        DeviceState saved = deviceStateService.update(deviceId, state);
        liveStreamService.publish(deviceId, "state", DeviceSnapshot.from(saved));

        telemetryService.ingestFromDevice(deviceId,
                state.isMotion(),
                state.isDoorOpen(),
                state.isEmergency(),
                state.getTemperature(),
                state.getHumidity());

        return ResponseEntity.ok(Map.of(
                "ok", true,
                "deviceId", deviceId,
                "armado", saved.isArmed()));
    }

    @GetMapping("/sites/{deviceId}/history")
    public List<Map<String, Object>> history(@PathVariable String deviceId) {
        List<SensorReading> readings = telemetryService.history(deviceId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SensorReading r : readings) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("t", r.getReceivedAt() != null ? r.getReceivedAt().toString() : null);
            item.put("temperatura", r.getTemperature());
            item.put("umidade", r.getHumidity());
            item.put("movimento", r.isMotionDetected());
            item.put("porta", r.isDoorOpen());
            item.put("emergencia", r.isPanicPressed());
            out.add(item);
        }
        return out;
    }

    @GetMapping("/sites/{deviceId}/events")
    public List<SecurityEvent> events(@PathVariable String deviceId) {
        return eventRepository.findTop100ByDeviceIdOrderByOccurredAtDesc(deviceId);
    }

    /**
     * Stream de tempo real (Server-Sent Events) com o estado e os eventos.
     */
    @GetMapping(value = "/sites/{deviceId}/stream", produces = "text/event-stream")
    public SseEmitter stream(@PathVariable String deviceId) {
        return liveStreamService.subscribe(deviceId);
    }

    /**
     * Envia comando para o firmware. O comando viaja por MQTT ate o ESP12E.
     */
    @PostMapping("/sites/{deviceId}/command")
    public ResponseEntity<?> command(
            @PathVariable String deviceId,
            @RequestBody(required = false) Map<String, String> body) {

        String acao = body != null && body.get("acao") != null
                ? body.get("acao").trim().toUpperCase()
                : "";

        String command = switch (acao) {
            case "ARMAR", "ARM", "TOGGLE_ARM" -> "ARMAR";
            case "DESARMAR", "DISARM" -> "DESARMAR";
            case "ALERTA", "ALERT", "ALERTA_ON" -> "ALERTA";
            case "ALERTA_OFF", "ALERT_OFF" -> "ALERTA_OFF";
            case "ALERTA_TOGGLE", "ALERT_TOGGLE" -> "ALERTA_TOGGLE";
            default -> "";
        };

        if (command.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "ok", false,
                    "msg", "Acao invalida: " + acao));
        }

        boolean sent = mqttBridgeService.sendCommand(deviceId, command);

        // Reflete a intencao no estado local para a UI responder na hora.
        if ("ARMAR".equals(command)) {
            deviceStateService.setArmed(deviceId, true);
        } else if ("DESARMAR".equals(command)) {
            deviceStateService.setArmed(deviceId, false);
        }

        return ResponseEntity.ok(Map.of(
                "ok", true,
                "sent", sent,
                "command", command,
                "mqttConnected", mqttBridgeService.isConnected(),
                "msg", sent
                        ? "Comando enviado ao dispositivo"
                        : "Comando enfileirado: MQTT desconectado"));
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("mqttConnected", mqttBridgeService.isConnected());
        out.put("broker", mqttBridgeService.broker());
        out.put("sites", deviceStateService.findAll().size());
        return out;
    }
}
