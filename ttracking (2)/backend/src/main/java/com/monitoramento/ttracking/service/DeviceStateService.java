package com.monitoramento.ttracking.service;

import com.monitoramento.ttracking.model.DeviceState;
import com.monitoramento.ttracking.repository.DeviceStateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Mantem o estado atual (ultimo conhecido) de cada instalacao.
 */
@Service
public class DeviceStateService {

    private final DeviceStateRepository repository;

    public DeviceStateService(DeviceStateRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public DeviceState update(String deviceId, DeviceState patch) {
        DeviceState state = repository.findByDeviceId(deviceId)
                .orElseGet(() -> new DeviceState(deviceId, patch.getSite()));

        if (patch.getSite() != null) {
            state.setSite(patch.getSite());
        }
        state.setArmed(patch.isArmed());
        state.setAlert(patch.isAlert());
        state.setSiteAlert(patch.isSiteAlert());
        state.setEmergency(patch.isEmergency());
        state.setMotion(patch.isMotion());
        state.setDoorOpen(patch.isDoorOpen());
        state.setTemperature(patch.getTemperature());
        state.setHumidity(patch.getHumidity());
        state.setOnline(patch.isOnline());
        state.setLastSeen(Instant.now());
        state.setUpdatedAt(Instant.now());

        return repository.save(state);
    }

    @Transactional
    public DeviceState setArmed(String deviceId, boolean armed) {
        DeviceState state = repository.findByDeviceId(deviceId).orElse(null);
        if (state == null) {
            state = new DeviceState(deviceId, deviceId);
        }
        state.setArmed(armed);
        state.setUpdatedAt(Instant.now());
        return repository.save(state);
    }

    @Transactional
    public DeviceState setOnline(String deviceId, boolean online) {
        DeviceState state = repository.findByDeviceId(deviceId).orElse(null);
        if (state == null) {
            if (!online) {
                return null;
            }
            state = new DeviceState(deviceId, deviceId);
        }
        state.setOnline(online);
        state.setUpdatedAt(Instant.now());
        if (online) {
            state.setLastSeen(Instant.now());
        }
        return repository.save(state);
    }

    @Transactional(readOnly = true)
    public List<DeviceState> findAll() {
        return repository.findAllByOrderByDeviceIdAsc();
    }

    @Transactional(readOnly = true)
    public DeviceState find(String deviceId) {
        return repository.findByDeviceId(deviceId).orElse(null);
    }
}
