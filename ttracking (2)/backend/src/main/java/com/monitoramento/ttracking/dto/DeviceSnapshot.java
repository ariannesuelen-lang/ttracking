package com.monitoramento.ttracking.dto;

import com.monitoramento.ttracking.model.DeviceState;

/**
 * Formato unico de estado consumido pelo app (celular) e pelo site.
 * Mantem os mesmos nomes usados pelo firmware ESP12E para facilitar a leitura.
 */
public record DeviceSnapshot(
        String deviceId,
        String site,
        boolean armado,
        boolean alerta,
        boolean alertaSite,
        boolean emergencia,
        boolean movimento,
        boolean porta,
        double temperatura,
        double umidade,
        boolean online,
        String lastSeen,
        long updatedAt
) {

    public static DeviceSnapshot from(DeviceState state) {
        return new DeviceSnapshot(
                state.getDeviceId(),
                state.getSite() != null ? state.getSite() : state.getDeviceId(),
                state.isArmed(),
                state.isAlert(),
                state.isSiteAlert(),
                state.isEmergency(),
                state.isMotion(),
                state.isDoorOpen(),
                state.getTemperature(),
                state.getHumidity(),
                state.isOnline(),
                state.getLastSeen() != null ? state.getLastSeen().toString() : null,
                state.getUpdatedAt() != null ? state.getUpdatedAt().toEpochMilli() : 0L
        );
    }
}
