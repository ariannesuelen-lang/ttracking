# TTracking — App de celular + Site + Backend

Junção das três peças do projeto:

| Peça | Onde está | Papel |
|---|---|---|
| Firmware ESP12E | `firmware/esp12e/esp12e.ino` | lê o Arduino (serial), publica estado no MQTT, recebe comandos |
| Firmware Arduino Uno | `firmware/arduino/projeto_arduino_uno.ino` | lê DHT22/PIR/Reed/botão, toca buzzer/LED, envia CSV pro ESP |
| Backend (hub) | `backend/` | Spring Boot: ponte MQTT ↔ API REST, histórico no banco, tempo real via SSE |
| App / site (PWA) | `web/` | instalável no celular, funciona como site, instala offline |

```
   ┌────────────┐  serial 9600  ┌─────────────┐
   │ Arduino Uno│ ─────────────► │   ESP-12E   │
   │ DHT/PIR/   │ ◄───────────── │  (firmware) │
   │ Reed/Buzzer│   ARMAR/ALERTA └──────┬──────┘
   └────────────┘                       │ MQTT (ttracking/{site}/...)
                                        ▼
                               ┌──────────────────┐
                               │  broker.hivemq   │
                               └────────┬─────────┘
                                        ▼
                               ┌──────────────────┐
                               │  Backend Spring  │──► H2/MariaDB (histórico)
                               │  (ponte + API)   │──► SSE (tempo real)
                               └────────┬─────────┘
                                        │ REST + SSE
                          ┌─────────────┴─────────────┐
                          ▼                           ▼
                   App de celular (PWA)          Site (Netlify)
```

## Como rodar

### 1. Só o app + site (recomendado para começar)

```bash
cd backend
./scripts/subir.sh
```

Abre **http://localhost:8080** — é o app (instalável) e a API juntos.
O backend já sobe com **banco H2 em arquivo** (`backend/data/`), sem precisar
instalar MariaDB nem MySQL.

Para testar sem o hardware, em outro terminal:

```bash
cd backend
./scripts/simulador.sh casa 24.5 61
```

### 2. Com Docker

```bash
cd backend
docker compose up --build
```

### 3. Site separado (Netlify)

O conteúdo de `web/` é o site. Suba a pasta `web/` no Netlify e edite
`web/config.js` apontando para o backend:

```js
window.TTRACKING_CONFIG = {
  api: "https://SEU-BACKEND.onrender.com",
  site: "casa",
  token: ""
};
```

Se o backend estiver fora do ar, o site **cai automaticamente** no modo MQTT
direto (broker HiveMQ) — continua funcionando, só perde o histórico.

### 4. App no celular

Com o site aberto no Chrome do Android: **menu → "Instalar aplicativo"**
(ou o botão “📲 Instalar app no celular” que aparece na tela).
No iPhone/Safari: **Compartilhar → Adicionar à Tela de Início**.

O app é um PWA: instala, abre em tela cheia, funciona offline e mostra notificação
de "instalado" pelo manifest.

## Conectar o hardware

### Firmware ESP-12E

No IDE do Arduino, placa **NodeMCU (ESP-12E) / ESP8266 Generic**,
bibliotecas em `Arduino/libraries`.

Para o ESP12E também reportar ao backend, edite em `esp12e.ino`:

```cpp
const char* BACKEND_URL="http://192.168.0.10:8080";  // IP do PC na rede
const char* BACKEND_TOKEN="";                          // se usar token
```

### Firmware Arduino Uno

Placa **Arduino Uno**, bibliotecas `DHT_sensor_library`, `Adafruit_Unified_Sensor`,
`DHT.h` (a pasta `Arduino/libraries` já tem tudo).

### Ligação serial entre os dois

| Arduino Uno | ESP-12E |
|---|---|
| D10 (RX) | D7 (TX) |
| D11 (TX) | D6 (RX) |
| GND | GND |

### MQTT

Tópicos usados (prefixo `ttracking`):

| Tópico | Direção | Conteúdo |
|---|---|---|
| `ttracking/{site}/dados` | ESP → nuvem | JSON do estado (retained) |
| `ttracking/{site}/status` | ESP → nuvem | `online` / `offline` (retained) |
| `ttracking/{site}/eventos` | ESP → nuvem | log de eventos |
| `ttracking/{site}/comando` | nuvem → ESP | `ARMAR`/`DESARMAR`/`ALERTA`/`ALERTA_OFF` |

## API do backend

| Método | Rota | Função |
|---|---|---|
| GET | `/api/health` | diagnóstico (MQTT conectado, nº de locais) |
| GET | `/api/sites` | lista de locais e status |
| GET | `/api/sites/{id}/state` | estado atual |
| POST | `/api/sites/{id}/state` | firmware envia estado por HTTP |
| GET | `/api/sites/{id}/history` | histórico de leituras |
| GET | `/api/sites/{id}/events` | eventos de segurança |
| GET | `/api/sites/{id}/stream` | SSE (tempo real) |
| POST | `/api/sites/{id}/command` | `{"acao":"ARMAR"}` → envia ao dispositivo |
| GET | `/docs` | Swagger UI |

Variáveis de ambiente:

| Variável | Padrão | Descrição |
|---|---|---|
| `PORT` | `8080` | porta HTTP |
| `DB_URL` | H2 em arquivo | JDBC do banco |
| `DB_USERNAME` / `DB_PASSWORD` | `sa` / vazio | credenciais |
| `DB_DRIVER` | `org.h2.Driver` | driver JDBC |
| `MQTT_ENABLED` | `true` | liga/desliga a ponte MQTT |
| `MQTT_BROKER` | `tcp://broker.hivemq.com:1883` | broker |
| `MQTT_TOPIC_PREFIX` | `ttracking` | prefixo dos tópicos |
| `TTRACKING_API_TOKEN` | vazio | token da API (vazio = aberta) |

## Testes

```bash
cd backend
./mvnw test
```

O teste `IntegracaoDispositivoTest` sobe a aplicação, simula o firmware
publicando no broker MQTT real e valida o ciclo inteiro: estado, histórico,
comando de volta ao dispositivo e stream SSE.

## Publicar o backend (Render/Railway/Fly)

1. Suba esta pasta `backend/` no repositório.
2. Build: `./mvnw -B -DskipTests package` · Start: `java -jar target/ttracking-1.0.0.jar`.
3. Defina `PORT` (o provedor injeta) e, se quiser, `TTRACKING_API_TOKEN`.
4. Aponte `web/config.js` para a URL gerada e atualize o site no Netlify.
5. No firmware, aponte `BACKEND_URL` para a mesma URL.

## Segurança

- O token do Telegram e as chaves SinricPro estão no firmware original —
  troque-os e **não publique o `.ino` com segredos** em repositório público.
- `TTRACKING_API_TOKEN` protege a API. O MQTT público é aberto: qualquer
  cliente que publique em `ttracking/{site}/comando` aciona o dispositivo.
  Para uso real, use um broker com usuário/senha (o backend já aceita
  `MQTT_USERNAME`/`MQTT_PASSWORD`) ou uma VPN.
