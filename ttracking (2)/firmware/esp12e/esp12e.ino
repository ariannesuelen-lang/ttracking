#include <ESP8266WiFi.h>
#include <ESP8266WebServer.h>
#include <WiFiManager.h>
#include <PubSubClient.h>
#include <SoftwareSerial.h>
#include <WiFiClientSecure.h>
#include <ESP8266HTTPClient.h>
#include <fauxmoESP.h>
#include <SinricPro.h>
#include <SinricProSwitch.h>
#include <time.h>

// ===== SINRICPRO =====
#define SINRIC_APP_KEY   "b929130c-b7fd-49e3-b564-fdc9035b1f24"
#define SINRIC_API_KEY   "b929130c-b7fd-49e3-b564-fdc9035b1f24"
#define SINRIC_DEVICE_ID "6b11ec1f7d04ce9fd678df7a"

// ===== CONFIGURAÇÕES =====
const char* ssid="_._"; const char* password="kuic6817";
const char* USER_WEB="admin";
const char* PASS_WEB="ttracking";
const char* siteCode="casa";
const char* NOME_SITE="Casa";
const char* TELEGRAM_TOKEN="8806861545:AAEHuPA-PPJvjzZnR1Z6nwvfJvdKZlor90E";
const char* TELEGRAM_CHAT="8238818843";
bool agendaAtiva=true; int horaDesarmar=8; int horaArmar=20;

// ===== BACKEND (opcional) =====
// Deixe BACKEND_URL vazio para rodar apenas com MQTT (sem backend).
// Exemplo local:  const char* BACKEND_URL="http://192.168.0.10:8080";
// Exemplo deploy: const char* BACKEND_URL="https://ttracking-backend.onrender.com";
const char* BACKEND_URL="";
const char* BACKEND_TOKEN="";   //so se o backend exigir TTRACKING_API_TOKEN
const unsigned long INTERVALO_POST_BACKEND=10000; // 10s

// ===== HIVEMQ PÚBLICO =====
const char* mqttServidor="broker.hivemq.com"; const int mqttPorta=1883;
char topicoDados[80], topicoStatus[80], topicoComando[80], topicoEventos[80];

WiFiClient espClient; PubSubClient mqtt(espClient);
WiFiClientSecure tls;
fauxmoESP fauxmo;
SinricProSwitch* switchTT = nullptr;
bool ultimoPowerEnviado = true;
String comandoMQTTPendente = "";
unsigned long ultimaPublicacao=0, ultimaTentativaMQTT=0, ultimoTelegram=0;
bool estadoMqttAnterior=false;

// ===== FILA DO TELEGRAM (assíncrono) =====
String filaTelegram = "";
unsigned long ultimoEnvioTelegram = 0;

WiFiManager wm;
const char* nomePortal="TTracking-Config"; const char* senhaPortal="12345678";
const char* nomeAP="TTracking"; const char* senhaAP="12345678";
bool modoAP=false;

SoftwareSerial arduinoSerial(D6,D7);
ESP8266WebServer server(80);

float temperatura=0,umidade=0;
bool movimento=false,portaAberta=false,sistemaArmado=true,alerta=false,emergencia=false;
bool dadosRecebidos=false,armadoArduino=false;
bool movAnt=false,portaAnt=false,alertaAnt=false,emergAnt=false;
String linhaSerial="";

bool overrideArmado=false,estadoDesejado=true,comandoPendente=false;
unsigned long momentoComando=0,proximoRetry=0; int tentativasComando=0;
bool alertaSite=false,alertaSiteArduino=false,alertaSiteDesejado=false,alertaSitePendente=false;
unsigned long momentoCmdAlerta=0,proximoRetryAlerta=0; int tentativasCmdAlerta=0;

unsigned long ultimoPostBackend=0;

// ===== LOG DE EVENTOS =====
struct Evento{char hora[9];char texto[44];};
Evento logEventos[50]; int logIdx=0,logCount=0;
void horaAtual(char* buf,int n){ time_t now=time(nullptr); struct tm* t=localtime(&now); snprintf(buf,n,"%02d:%02d:%02d",t->tm_hour,t->tm_min,t->tm_sec); }
void registrarEvento(const char* texto){
  horaAtual(logEventos[logIdx].hora,9);
  strncpy(logEventos[logIdx].texto,texto,43); logEventos[logIdx].texto[43]=0;
  logIdx=(logIdx+1)%50; if(logCount<50)logCount++;
  char p[80]; snprintf(p,sizeof(p),"%.8s %.40s",logEventos[(logIdx+49)%50].hora,texto);
  if(mqtt.connected()) mqtt.publish(topicoEventos,p,true);
}

// ===== TELEGRAM (só agenda) =====
void telegram(const char* msg){ filaTelegram = msg; }

void processarTelegram(){
  if(filaTelegram.length()==0) return;
  if(millis()-ultimoEnvioTelegram < 3000) return;
  if(modoAP || WiFi.status()!=WL_CONNECTED) { filaTelegram=""; return; }
  ultimoEnvioTelegram = millis();
  tls.setInsecure();
  if(tls.connect("api.telegram.org",443)){
    String body=String("{\"chat_id\":")+TELEGRAM_CHAT+",\"text\":\"TTracking: "+filaTelegram+"\"}";
    tls.print(String("POST /bot")+TELEGRAM_TOKEN+"/sendMessage HTTP/1.1\r\nHost: api.telegram.org\r\nContent-Type: application/json\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body);
    tls.flush(); tls.stop();
  }
  filaTelegram="";
}

unsigned long ultimoStatus=0; const unsigned long intervaloStatus=10000;
void pausaArduino(){arduinoSerial.end();} void retomaArduino(){Serial.flush();arduinoSerial.begin(9600);}
void imprimirStatus(){
  pausaArduino(); Serial.println(); Serial.println("==== TTracking ====");
  Serial.print("Site: ");Serial.println(NOME_SITE);
  Serial.print("WiFi: ");Serial.println(WiFi.status()==WL_CONNECTED?WiFi.SSID().c_str():(modoAP?"AP":"off"));
  Serial.print("MQTT: ");Serial.println(mqtt.connected()?"ok":"off");
  Serial.print("Sistema: ");Serial.println(sistemaArmado?"ARMADO":"DESARMADO");
  Serial.println("===================="); retomaArduino();
}
void portalAberto(WiFiManager*w){Serial.println("PORTAL: conecte em "+String(nomePortal));}

const char pagina[] PROGMEM = R"rawliteral(
<!DOCTYPE html><html lang="pt-BR"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>TTracking</title><style>
*{box-sizing:border-box;margin:0;padding:0}
:root{--bg:#0b1220;--sf:#121c30;--ink:#e8eef7;--mut:#8fa3bd;--ln:#22314b;--g:#22c55e;--a:#f59e0b;--r:#ef4444;--b:#38bdf8}
html{scrollbar-color:#2c3e5c #0b1220}::-webkit-scrollbar{width:10px}::-webkit-scrollbar-thumb{background:#2c3e5c;border-radius:8px}
body{font-family:Arial;background:radial-gradient(1200px 600px at 80% -10%,#16233c,var(--bg));color:var(--ink);padding:20px}
.c{max-width:1100px;margin:auto}
header{background:linear-gradient(120deg,#152c48,#1b3a5f);padding:22px;border-radius:16px;margin-bottom:16px;border:1px solid var(--ln)}
header h1{font-size:26px}header p{color:#cbd7e5}.cx{font-size:13px;margin-top:8px;color:#9fd3ff}
.box{background:var(--sf);border:1px solid var(--ln);border-radius:16px;padding:20px;margin-bottom:16px}
h2{font-size:15px;color:var(--mut);text-transform:uppercase;margin-bottom:12px}
.estado{display:inline-block;padding:9px 16px;border-radius:30px;font-weight:bold;font-size:14px}
.armado{background:#123524;color:#7ef0a8;border:1px solid #1f6b3f}.desarmado{background:#2a3648;color:#c3cfe0}
.ctrl{display:flex;flex-wrap:wrap;gap:12px;align-items:center;justify-content:space-between}
.grp{display:flex;flex-direction:column;gap:6px}
.led{width:12px;height:12px;border-radius:50%;display:inline-block;margin-right:8px}
.led.on{background:var(--g);box-shadow:0 0 12px var(--g);animation:p 1.6s infinite}.led.off{background:#5b6b84}
@keyframes p{50%{opacity:.45}}
.btn{border:0;cursor:pointer;font-weight:bold;font-size:14px;padding:12px 20px;border-radius:12px;color:#fff}
.btn:active{transform:scale(.96)}.btn[disabled]{opacity:.45;cursor:not-allowed}
.armar{background:linear-gradient(120deg,#16a34a,#22c55e)}.desarmar{background:linear-gradient(120deg,#f59e0b,#ef4444)}
.alerta{background:linear-gradient(120deg,#f59e0b,#f97316)}.alerta-off{background:#2a3648;border:1px solid #3b4c66;color:#c3cfe0}
.pd{font-size:12px;color:var(--a)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:14px;margin-bottom:16px}
.card{background:var(--sf);border:1px solid var(--ln);border-radius:16px;padding:18px}
.card h3{font-size:12px;color:var(--mut);margin-bottom:10px}.v{font-size:26px;font-weight:bold;color:#bfe0ff}.d{font-size:11px;color:var(--mut);margin-top:6px}
canvas{width:100%;height:160px;background:#0d1626;border-radius:10px}
.msg{padding:12px;border-radius:10px;margin-bottom:8px;font-weight:bold}
.normal{background:#123524;color:#7ef0a8}.aviso{background:#3a2c10;color:#ffd48a}.critico{background:#3a1414;color:#ff9d9d}
#log{list-style:none;max-height:180px;overflow:auto;font-size:13px}
#log li{padding:6px 4px;border-bottom:1px solid var(--ln);color:#cfe0f5}
#log li b{color:var(--b);margin-right:8px}
.rodape{text-align:center;color:var(--mut);font-size:12px;margin-top:18px}
#toast{position:fixed;left:50%;bottom:22px;transform:translateX(-50%) translateY(20px);background:#1b2a44;border:1px solid var(--ln);padding:11px 20px;border-radius:12px;opacity:0;pointer-events:none;transition:.3s;font-weight:bold}
#toast.show{opacity:1;transform:translateX(-50%)}
@media(max-width:500px){.ctrl{flex-direction:column;align-items:stretch}.btn{width:100%}}
</style></head><body><div class="c">
<header><h1>TTracking — <span id="nomeSite"></span></h1><p>Monitoramento e segurança</p><div class="cx" id="conexao">Conectando...</div></header>
<div class="box"><h2>Estado</h2><span id="estadoSistema" class="estado desarmado">AGUARDANDO</span>
<div style="margin-top:10px;font-size:13px;color:var(--mut)" id="agenda"></div></div>
<div class="box ctrl">
 <div class="grp"><div><span id="led" class="led off"></span><strong id="ct">Desarmado</strong></div><div class="pd" id="pd"></div><button id="bt" class="btn armar" onclick="alt()">ARMAR</button></div>
 <div class="grp"><div><strong>Alerta remoto</strong></div><div class="pd" id="pda"></div><button id="ba" class="btn alerta" onclick="altA()">ACIONAR ALERTA</button></div>
</div>
<div class="grid">
 <div class="card"><h3>Temperatura</h3><div class="v" id="temp">--</div><div class="d">°C</div></div>
 <div class="card"><h3>Umidade</h3><div class="v" id="umi">--</div><div class="d">%</div></div>
 <div class="card"><h3>Movimento</h3><div class="v" id="mov">--</div><div class="d">PIR</div></div>
 <div class="card"><h3>Porta</h3><div class="v" id="por">--</div><div class="d">Reed</div></div>
</div>
<div class="box"><h2>Histórico (2 min)</h2><canvas id="graf" width="900" height="160"></canvas></div>
<div class="box"><h2>Alertas</h2><div id="al" class="msg normal">Nenhum.</div><div id="em" class="msg normal">Emergência off.</div></div>
<div class="box"><h2>Log de eventos</h2><ul id="log"></ul></div>
<div class="rodape">TTracking</div></div><div id="toast"></div>
<script>
let armado=false,alSite=false,T=[],U=[];
const $=id=>document.getElementById(id);
function toast(m){const t=$('toast');t.textContent=m;t.classList.add('show');clearTimeout(t.h);t.h=setTimeout(()=>t.classList.remove('show'),2500);}
async function alt(){$('bt').disabled=true;try{const r=await fetch('/comando?acao=alternar',{method:'POST'});const j=await r.json();toast(j.armado?'ARMADO':'DESARMADO');}catch(e){toast('Falha');}$('bt').disabled=false;}
async function altA(){$('ba').disabled=true;try{const r=await fetch('/comando?acao=alerta_toggle',{method:'POST'});const j=await r.json();toast(j.ok?(j.alertaSite?'Alerta ON':'Alerta off'):(j.msg||'Recusado'));}catch(e){toast('Falha');}setTimeout(()=>$('ba').disabled=!armado,400);}
function desenhar(){const c=$('graf'),x=c.getContext('2d');x.clearRect(0,0,c.width,c.height);
 const serie=(arr,cor)=>{if(arr.length<2)return;x.beginPath();x.strokeStyle=cor;x.lineWidth=2;
  arr.forEach((v,i)=>{const px=i/119*c.width,py=c.height-((v-10)/(45-10))*c.height;i?x.lineTo(px,py):x.moveTo(px,py);});x.stroke();};
 serie(T,'#38bdf8');serie(U,'#22c55e');}
function aplicar(d){
 armado=!!d.armado;alSite=!!d.alertaSite;
 $('nomeSite').textContent=d.site||'';
 $('temp').textContent=Number(d.temperatura).toFixed(1);$('umi').textContent=Number(d.umidade).toFixed(1);
 $('mov').textContent=d.movimento?'SIM':'NÃO';$('por').textContent=d.porta?'ABERTA':'FECHADA';
 T.push(d.temperatura);U.push(d.umidade);if(T.length>120){T.shift();U.shift();}desenhar();
 const e=$('estadoSistema');e.textContent=d.armado?'ARMADO':'DESARMADO';e.className='estado '+(d.armado?'armado':'desarmado');
 $('led').className='led '+(d.armado?'on':'off');$('ct').textContent=d.armado?'Armado':'Desarmado';
 $('bt').textContent=d.armado?'DESARMAR':'ARMAR';$('bt').className='btn '+(d.armado?'desarmar':'armar');
 $('pd').textContent=d.pendente?'confirmando...':'';
 $('ba').textContent=d.alertaSite?'CANCELAR':'ACIONAR ALERTA';$('ba').className='btn '+(d.alertaSite?'alerta-off':'alerta');$('ba').disabled=!d.armado;
 $('pda').textContent=d.pendenteAlerta?'confirmando...':(!d.armado?'arme para usar':'');
 $('agenda').textContent=d.agendaAtiva?('Agenda: desarma '+String(d.horaDesarmar).padStart(2,'0')+':00 / arma '+String(d.horaArmar).padStart(2,'0')+':00'):'Agenda desativada';
 const a=$('al');
 if(!d.armado){a.textContent='Desarmado: alertas off.';a.className='msg normal';}
 else if(d.emergencia){a.textContent='EMERGÊNCIA!';a.className='msg critico';}
 else if(d.alertaSite){a.textContent='ALERTA DO SITE (intermitente)';a.className='msg aviso';}
 else if(d.alerta){a.textContent='ALERTA ATIVO';a.className='msg aviso';}
 else{a.textContent='Nenhum alerta.';a.className='msg normal';}
 const em=$('em');em.textContent=d.emergencia?'EMERGÊNCIA ACIONADA!':'Emergência off.';em.className='msg '+(d.emergencia?'critico':'normal');
}
async function atualizar(){try{const r=await fetch('/dados',{cache:'no-store'});aplicar(await r.json());$('conexao').textContent='● Conectado';}catch(e){$('conexao').textContent='● Sem conexão (login?)';}}
async function carregarLog(){try{const r=await fetch('/log');const l=await r.json();
 $('log').innerHTML=l.map(e=>'<li><b>'+e.h+'</b>'+e.t+'</li>').join('');}catch(e){}}
atualizar();carregarLog();setInterval(atualizar,1000);setInterval(carregarLog,5000);
</script></body></html>
)rawliteral";

void processarDados(String linha){
  linha.trim(); if(!linha.length())return;
  int com=0; for(unsigned i=0;i<linha.length();i++)if(linha.charAt(i)==',')com++;
  if(com<6)return; int n=(com>=7)?8:7;
  float v[8]; int ini=0,sep;
  for(int i=0;i<n;i++){sep=linha.indexOf(',',ini); if(i<n-1&&sep==-1)return;
    String c=(i<n-1)?linha.substring(ini,sep):linha.substring(ini); if(i<n-1)ini=sep+1; v[i]=c.toFloat();}
  temperatura=v[0];umidade=v[1];movimento=v[2]!=0;portaAberta=v[3]!=0;
  armadoArduino=v[4]!=0;alerta=v[5]!=0;emergencia=v[6]!=0;
  if(n==8)alertaSiteArduino=v[7]!=0;
  if(overrideArmado){ if(armadoArduino==estadoDesejado){overrideArmado=false;comandoPendente=false;} else sistemaArmado=estadoDesejado; }
  else sistemaArmado=armadoArduino;
  if(alertaSitePendente){ if(alertaSiteArduino==alertaSiteDesejado){alertaSitePendente=false;alertaSite=alertaSiteDesejado;} else alertaSite=alertaSiteDesejado; }
  else alertaSite=alertaSiteArduino;
  if(sistemaArmado&&portaAberta&&!portaAnt){registrarEvento("Porta aberta");telegram("porta aberta!");}
  if(sistemaArmado&&movimento&&!movAnt){registrarEvento("Movimento");telegram("movimento detectado!");}
  if(alerta&&!alertaAnt){registrarEvento("Alerta acionado");telegram("ALERTA acionado!");}
  if(emergencia&&!emergAnt){registrarEvento("EMERGENCIA");telegram("EMERGENCIA!");}
  movAnt=movimento;portaAnt=portaAberta;alertaAnt=alerta;emergAnt=emergencia;
  dadosRecebidos=true;
}
void receberArduino(){while(arduinoSerial.available()){char c=arduinoSerial.read();
 if(c=='\n'){processarDados(linhaSerial);linhaSerial="";}else if(c!='\r'){if(linhaSerial.length()<100)linhaSerial+=c;else linhaSerial="";}}}

void montarJSON(char*b,size_t t){snprintf(b,t,
 "{\"site\":\"%s\",\"temperatura\":%.1f,\"umidade\":%.1f,\"movimento\":%s,\"porta\":%s,\"armado\":%s,\"alerta\":%s,\"emergencia\":%s,\"pendente\":%s,\"alertaSite\":%s,\"pendenteAlerta\":%s,\"agendaAtiva\":%s,\"horaArmar\":%d,\"horaDesarmar\":%d}",
 NOME_SITE,temperatura,umidade,movimento?"true":"false",portaAberta?"true":"false",sistemaArmado?"true":"false",
 alerta?"true":"false",emergencia?"true":"false",comandoPendente?"true":"false",alertaSite?"true":"false",
 alertaSitePendente?"true":"false",agendaAtiva?"true":"false",horaArmar,horaDesarmar);}
void publicarAgora(){if(mqtt.connected()){char p[300];montarJSON(p,sizeof(p));mqtt.publish(topicoDados,p,true);}}

// Envia o estado ao backend por HTTP (além do MQTT), para gerar histórico no banco.
void enviarAoBackend(){
  if(!BACKEND_URL[0]) return;
  if(modoAP || WiFi.status()!=WL_CONNECTED) return;
  char p[300]; montarJSON(p,sizeof(p));
  String url=String(BACKEND_URL)+"/api/sites/"+String(siteCode)+"/state";
  HTTPClient http;
  if(url.startsWith("https://")){ WiFiClientSecure csec; csec.setInsecure(); http.begin(csec,url); }
  else { WiFiClient httpc; http.begin(httpc,url); }
  http.setTimeout(5000);
  if(BACKEND_TOKEN[0]) http.addHeader("X-TT-Token",BACKEND_TOKEN);
  http.addHeader("Content-Type","application/json");
  int code=http.POST((uint8_t*)p,strlen(p));
  http.end();
}

void aplicarComando(bool armar){
  estadoDesejado=armar;sistemaArmado=armar;overrideArmado=true;comandoPendente=true;momentoComando=millis();
  tentativasComando=1;proximoRetry=millis()+200;
  arduinoSerial.println(armar?"ARMAR":"DESARMAR");
  registrarEvento(armar?"Armado pelo site":"Desarmado pelo site");
  telegram(armar?"sistema ARMADO":"sistema DESARMADO");
  publicarAgora();
}
void aplicarAlerta(bool ligar){
  if(ligar&&!sistemaArmado)return;
  alertaSiteDesejado=ligar;alertaSite=ligar;alertaSitePendente=true;momentoCmdAlerta=millis();
  tentativasCmdAlerta=1;proximoRetryAlerta=millis()+200;
  arduinoSerial.println(ligar?"ALERTA":"ALERTA_OFF");
  registrarEvento(ligar?"Alerta do site ON":"Alerta do site off");
  if(ligar)telegram("alerta acionado pelo site");
  publicarAgora();
}

bool onPowerState(const String &deviceId, bool &state){
  aplicarComando(state);
  return true;
}

void receberComandoMQTT(char* t, byte* p, unsigned int l){
  String m;
  for(unsigned int i=0; i<l; i++) m += (char)p[i];
  m.trim();
  m.toUpperCase();
  comandoMQTTPendente = m;
}

void conectarMQTT(){
 if(modoAP||WiFi.status()!=WL_CONNECTED)return;
 bool ag=mqtt.connected();
 if(!ag&&millis()-ultimaTentativaMQTT>=5000){ultimaTentativaMQTT=millis();
  String id="TT-"+String(siteCode)+"-"+String(ESP.getChipId(),HEX);
  mqtt.connect(id.c_str(),nullptr,nullptr,topicoStatus,1,true,"offline");
  ag=mqtt.connected(); if(ag){mqtt.publish(topicoStatus,"online",true);mqtt.subscribe(topicoComando);}}
 if(ag!=estadoMqttAnterior){estadoMqttAnterior=ag;pausaArduino();Serial.println(ag?"MQTT ok":"MQTT off");retomaArduino();}
}

bool autenticado(){ if(!server.authenticate(USER_WEB,PASS_WEB)){server.requestAuthentication();return false;} return true; }
void paginaInicial(){ if(!autenticado())return; server.send_P(200,"text/html; charset=utf-8",pagina); }
void enviarJSON(){ if(!autenticado())return; char p[300];montarJSON(p,sizeof(p));server.sendHeader("Cache-Control","no-store");server.send(200,"application/json",p); }
void enviarLog(){ if(!autenticado())return;
 String j="["; for(int i=0;i<logCount;i++){int idx=(logIdx-1-i+50)%50;
  if(i)j+=","; j+="{\"h\":\""+String(logEventos[idx].hora)+"\",\"t\":\""+String(logEventos[idx].texto)+"\"}";} j+="]";
 server.sendHeader("Cache-Control","no-store");server.send(200,"application/json",j); }
void receberComandoHTTP(){ if(!autenticado())return;
 String a=server.arg("acao"); if(a=="")a=server.arg("plain"); a.trim();a.toLowerCase();
 bool ok=true; const char*msg="";
 if(a=="armar")aplicarComando(true); else if(a=="desarmar")aplicarComando(false);
 else if(a=="alternar"||a=="toggle")aplicarComando(!sistemaArmado);
 else if(a=="alerta"){if(sistemaArmado)aplicarAlerta(true);else{ok=false;msg="Arme primeiro";}}
 else if(a=="alerta_off")aplicarAlerta(false);
 else if(a=="alerta_toggle"){if(!sistemaArmado&&!alertaSite){ok=false;msg="Arme primeiro";}else aplicarAlerta(!alertaSite);}
 else if(a=="agenda_on")agendaAtiva=true; else if(a=="agenda_off")agendaAtiva=false;
 else{ok=false;msg="Invalido";}
 char r[160];snprintf(r,sizeof(r),"{\"ok\":%s,\"armado\":%s,\"alertaSite\":%s,\"msg\":\"%s\"}",ok?"true":"false",sistemaArmado?"true":"false",alertaSite?"true":"false",msg);
 server.sendHeader("Cache-Control","no-store");server.send(ok?200:400,"application/json",r);}

int ultimoMinutoAgenda=-1;
void verificarAgenda(){
 if(!agendaAtiva)return; time_t now=time(nullptr); struct tm* t=localtime(&now);
 int min=t->tm_hour*60+t->tm_min; if(min==ultimoMinutoAgenda)return; ultimoMinutoAgenda=min;
 if(t->tm_hour==horaDesarmar&&t->tm_min==0&&sistemaArmado){aplicarComando(false);registrarEvento("Agenda: desarmou");}
 if(t->tm_hour==horaArmar&&t->tm_min==0&&!sistemaArmado){aplicarComando(true);registrarEvento("Agenda: armou");}
}

void setup(){
 Serial.begin(115200); delay(2500);
 snprintf(topicoDados,sizeof(topicoDados),"ttracking/%s/dados",siteCode);
 snprintf(topicoStatus,sizeof(topicoStatus),"ttracking/%s/status",siteCode);
 snprintf(topicoComando,sizeof(topicoComando),"ttracking/%s/comando",siteCode);
 snprintf(topicoEventos,sizeof(topicoEventos),"ttracking/%s/eventos",siteCode);
 Serial.println("TTracking iniciado | site "+String(NOME_SITE));
 configTime("BRT+3","pool.ntp.org");
 Serial.print("Wi-Fi");
 WiFi.mode(WIFI_STA);WiFi.setAutoReconnect(true);WiFi.begin(ssid,password);
 unsigned long t0=millis();
 while(WiFi.status()!=WL_CONNECTED&&millis()-t0<15000){delay(500);Serial.print(".");yield();}
 bool con=(WiFi.status()==WL_CONNECTED);
 if(!con){wm.setDebugOutput(false);wm.setConnectTimeout(10);wm.setConfigPortalTimeout(180);wm.setAPCallback(portalAberto);con=wm.autoConnect(nomePortal,senhaPortal);}
 Serial.println(); if(con){modoAP=false;Serial.print("IP: http://");Serial.println(WiFi.localIP());}
 else{modoAP=true;WiFi.mode(WIFI_AP);WiFi.softAP(nomeAP,senhaAP);delay(100);Serial.println("MODO AP");}
 server.on("/",HTTP_GET,paginaInicial);
 server.on("/dados",HTTP_GET,enviarJSON);
 server.on("/log",HTTP_GET,enviarLog);
 server.on("/comando",HTTP_POST,receberComandoHTTP);
 server.on("/comando",HTTP_GET,receberComandoHTTP);
 server.begin(); Serial.println("Servidor ok (login: "+String(USER_WEB)+")");
 mqtt.setServer(mqttServidor,mqttPorta);mqtt.setBufferSize(512);mqtt.setKeepAlive(30);mqtt.setSocketTimeout(3);mqtt.setCallback(receberComandoMQTT);
 if(con){
   fauxmo.addDevice("t tracking"); fauxmo.addDevice("alerta t tracking");
   fauxmo.onSetState([](unsigned char id,const char*name,bool state,unsigned char v){
     if(strcmp(name,"t tracking")==0)aplicarComando(state);
     else if(strcmp(name,"alerta t tracking")==0)aplicarAlerta(state);});
   SinricProSwitch &mySwitch = SinricPro[SINRIC_DEVICE_ID];
   mySwitch.onPowerState(onPowerState);
   switchTT = &mySwitch;
   SinricPro.begin(SINRIC_APP_KEY, SINRIC_API_KEY);
   Serial.println("SinricPro (Google Assistente) iniciado");
 }
 registrarEvento("Sistema iniciado");
 Serial.flush(); arduinoSerial.begin(9600);
}

void loop(){
 receberArduino(); server.handleClient(); conectarMQTT();

 if (comandoMQTTPendente.length()) {
   String m = comandoMQTTPendente;
   comandoMQTTPendente = "";
   if (m == "ARMAR") aplicarComando(true);
   else if (m == "DESARMAR") aplicarComando(false);
   else if (m == "ALERTA") aplicarAlerta(true);
   else if (m == "ALERTA_OFF") aplicarAlerta(false);
   else if (m == "ALERTA_TOGGLE") aplicarAlerta(!alertaSite);
 }

 if(!modoAP&&WiFi.status()==WL_CONNECTED){
   fauxmo.handle();
   SinricPro.handle();
   if(switchTT&&sistemaArmado!=ultimoPowerEnviado){
     ultimoPowerEnviado=sistemaArmado;
     switchTT->sendPowerStateEvent(sistemaArmado);
   }
 }
 if(comandoPendente&&tentativasComando<3&&millis()>=proximoRetry){arduinoSerial.println(estadoDesejado?"ARMAR":"DESARMAR");tentativasComando++;proximoRetry=millis()+200;}
 if(comandoPendente&&millis()-momentoComando>5000){comandoPendente=false;overrideArmado=false;sistemaArmado=armadoArduino;}
 if(alertaSitePendente&&tentativasCmdAlerta<3&&millis()>=proximoRetryAlerta){arduinoSerial.println(alertaSiteDesejado?"ALERTA":"ALERTA_OFF");tentativasCmdAlerta++;proximoRetryAlerta=millis()+200;}
 if(alertaSitePendente&&millis()-momentoCmdAlerta>5000){alertaSitePendente=false;alertaSite=alertaSiteArduino;}
 verificarAgenda();
 if(mqtt.connected()){mqtt.loop(); if(millis()-ultimaPublicacao>=1000){ultimaPublicacao=millis();publicarAgora();}}

 if(BACKEND_URL[0]&&millis()-ultimoPostBackend>=INTERVALO_POST_BACKEND){
   ultimoPostBackend=millis();
   enviarAoBackend();
 }

 processarTelegram();

 if(millis()-ultimoStatus>=intervaloStatus){ultimoStatus=millis();imprimirStatus();}
 yield();
}