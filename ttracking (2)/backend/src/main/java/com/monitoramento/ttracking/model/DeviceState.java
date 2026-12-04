package com.monitoramento.ttracking.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Estado atual (ultimo conhecido) de um site/instalacao.
 * Uma linha por deviceId (codigo do local, ex.: "casa").
 */
@Entity
@Table(name = "device_states")
public class DeviceState {

    @Id
    @Column(name = "device_id", length = 50)
    private String deviceId;

    @Column(length = 80)
    private String site;

    @Column(nullable = false)
    private boolean armed = false;

    @Column(nullable = false)
    private boolean alert = false;

    @Column(nullable = false)
    private boolean siteAlert = false;

    @Column(nullable = false)
    private boolean emergency = false;

    @Column(nullable = false)
    private boolean motion = false;

    @Column(nullable = false)
    private boolean doorOpen = false;

    private double temperature = 0;
    private double humidity = 0;

    @Column(nullable = false)
    private boolean online = false;

    private Instant lastSeen;
    private Instant updatedAt = Instant.now();

    protected DeviceState() {
    }

    public DeviceState(String deviceId, String site) {
        this.deviceId = deviceId;
        this.site = site;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public String getSite() {
        return site;
    }

    public void setSite(String site) {
        this.site = site;
    }

    public boolean isArmed() {
        return armed;
    }

    public void setArmed(boolean armed) {
        this.armed = armed;
    }

    public boolean isAlert() {
        return alert;
    }

    public void setAlert(boolean alert) {
        this.alert = alert;
    }

    public boolean isSiteAlert() {
        return siteAlert;
    }

    public void setSiteAlert(boolean siteAlert) {
        this.siteAlert = siteAlert;
    }

    public boolean isEmergency() {
        return emergency;
    }

    public void setEmergency(boolean emergency) {
        this.emergency = emergency;
    }

    public boolean isMotion() {
        return motion;
    }

    public void setMotion(boolean motion) {
        this.motion = motion;
    }

    public boolean isDoorOpen() {
        return doorOpen;
    }

    public void setDoorOpen(boolean doorOpen) {
        this.doorOpen = doorOpen;
    }

    public double getTemperature() {
        return temperature;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public double getHumidity() {
        return humidity;
    }

    public void setHumidity(double humidity) {
        this.humidity = humidity;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public Instant getLastSeen() {
        return lastSeen;
    }

    public void setLastSeen(Instant lastSeen) {
        this.lastSeen = lastSeen;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
