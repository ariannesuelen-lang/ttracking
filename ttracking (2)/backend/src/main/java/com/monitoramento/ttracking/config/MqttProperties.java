package com.monitoramento.ttracking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Propriedades da ponte MQTT (firmware ESP12E <-> backend).
 */
@Component
@ConfigurationProperties(prefix = "ttracking.mqtt")
public class MqttProperties {

    private boolean enabled = true;
    private String broker = "tcp://broker.hivemq.com:1883";
    private String clientId = "ttracking-backend";
    private String username = "";
    private String password = "";
    private String topicPrefix = "ttracking";
    private int qos = 1;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBroker() {
        return broker;
    }

    public void setBroker(String broker) {
        this.broker = broker;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getTopicPrefix() {
        return topicPrefix;
    }

    public void setTopicPrefix(String topicPrefix) {
        this.topicPrefix = topicPrefix;
    }

    public int getQos() {
        return qos;
    }

    public void setQos(int qos) {
        this.qos = qos;
    }

    public String topicDados(String site) {
        return topicPrefix + "/" + site + "/dados";
    }

    public String topicStatus(String site) {
        return topicPrefix + "/" + site + "/status";
    }

    public String topicComando(String site) {
        return topicPrefix + "/" + site + "/comando";
    }

    public String topicEventos(String site) {
        return topicPrefix + "/" + site + "/eventos";
    }
}
