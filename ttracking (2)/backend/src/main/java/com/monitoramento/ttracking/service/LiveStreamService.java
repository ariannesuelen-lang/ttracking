package com.monitoramento.ttracking.service;

import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Distribui o estado ao vivo (Server-Sent Events) para o app e o site.
 */
@Service
public class LiveStreamService {

    private static final long TIMEOUT_MS = 0L; // sem timeout

    private final Map<String, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(String deviceId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        CopyOnWriteArrayList<SseEmitter> list =
                emitters.computeIfAbsent(deviceId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        emitter.onCompletion(() -> remove(deviceId, emitter));
        emitter.onTimeout(() -> remove(deviceId, emitter));
        emitter.onError(e -> remove(deviceId, emitter));

        try {
            emitter.send(SseEmitter.event().name("connected")
                    .data(Map.of("ok", true, "deviceId", deviceId)));
        } catch (IOException ignored) {
            remove(deviceId, emitter);
        }
        return emitter;
    }

    public void publish(String deviceId, String event, Object payload) {
        CopyOnWriteArrayList<SseEmitter> list = emitters.get(deviceId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name(event).data(payload));
            } catch (Exception e) {
                remove(deviceId, emitter);
            }
        }
    }

    public int count(String deviceId) {
        CopyOnWriteArrayList<SseEmitter> list = emitters.get(deviceId);
        return list == null ? 0 : list.size();
    }

    private void remove(String deviceId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emitters.get(deviceId);
        if (list != null) {
            list.remove(emitter);
        }
    }
}
