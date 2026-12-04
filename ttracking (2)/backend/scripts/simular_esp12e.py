#!/usr/bin/env python3
"""
Simulador do firmware ESP12E para testes.

Publica o estado do sistema nos topicos MQTT exatamente como o sketch
esp12e.ino faz, aplica os comandos recebidos (como o Arduino/ESP reais) e
imprime tudo que acontece.

Uso:
  python3 simular_esp12e.py [site] [temperatura] [umidade]
"""
import json
import random
import sys
import time

import paho.mqtt.client as mqtt

SITE = sys.argv[1] if len(sys.argv) > 1 else "casa"
BROKER = "broker.hivemq.com"
PORT = 1883
PREFIX = "ttracking"

estado_atual = {
    "site": SITE.capitalize(),
    "temperatura": 24.0,
    "umidade": 58.0,
    "movimento": False,
    "porta": False,
    "armado": True,
    "alerta": False,
    "emergencia": False,
    "pendente": False,
    "alertaSite": False,
    "pendenteAlerta": False,
    "agendaAtiva": True,
    "horaArmar": 20,
    "horaDesarmar": 8,
}


def log(msg):
    print(f"[sim] {msg}", flush=True)


def on_connect(client, userdata, flags, reason_code, properties=None):
    log(f"conectado ({reason_code})")
    client.subscribe(f"{PREFIX}/{SITE}/comando", qos=1)
    client.publish(f"{PREFIX}/{SITE}/status", "online", qos=1, retain=True)


def on_message(client, userdata, msg):
    comando = msg.payload.decode("utf-8", "replace").strip().upper()
    log(f"comando recebido: {comando}")
    if comando == "ARMAR":
        estado_atual["armado"] = True
    elif comando == "DESARMAR":
        estado_atual["armado"] = False
    elif comando == "ALERTA":
        estado_atual["alertaSite"] = True
    elif comando == "ALERTA_OFF":
        estado_atual["alertaSite"] = False
    elif comando == "ALERTA_TOGGLE":
        estado_atual["alertaSite"] = not estado_atual["alertaSite"]
    else:
        log("comando ignorado")
        return
    estado_atual["alerta"] = estado_atual["armado"] and (
        estado_atual["alertaSite"] or estado_atual["movimento"] or estado_atual["porta"]
    )
    client.publish(
        f"{PREFIX}/{SITE}/dados",
        json.dumps(estado_atual),
        qos=1,
        retain=True,
    )


def main():
    if len(sys.argv) > 2:
        estado_atual["temperatura"] = float(sys.argv[2])
    if len(sys.argv) > 3:
        estado_atual["umidade"] = float(sys.argv[3])

    client = mqtt.Client(
        mqtt.CallbackAPIVersion.VERSION2,
        client_id=f"sim-esp12e-{SITE}-{random.randint(1000, 9999)}",
        clean_session=True,
        protocol=mqtt.MQTTv311,
    )
    client.on_connect = on_connect
    client.on_message = on_message
    client.connect(BROKER, PORT, 60)
    client.loop_start()

    try:
        while True:
            estado_atual["temperatura"] = round(
                estado_atual["temperatura"] + random.uniform(-0.4, 0.4), 1
            )
            estado_atual["umidade"] = round(
                estado_atual["umidade"] + random.uniform(-1.0, 1.0), 1
            )
            client.publish(
                f"{PREFIX}/{SITE}/dados",
                json.dumps(estado_atual),
                qos=1,
                retain=True,
            )
            time.sleep(2)
    except KeyboardInterrupt:
        log("encerrando")
    finally:
        client.publish(f"{PREFIX}/{SITE}/status", "offline", qos=1, retain=True)
        client.loop_stop()
        client.disconnect()


if __name__ == "__main__":
    main()
