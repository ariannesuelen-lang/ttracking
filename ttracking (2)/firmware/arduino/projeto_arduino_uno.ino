#include <DHT.h>
#include <SoftwareSerial.h>

#define PINO_LED 9
#define PINO_BUZZER 8
#define PINO_DHT 5
#define PINO_BOTAO 4
#define PINO_REED 3
#define PINO_PIR 2
#define TIPO_DHT DHT22

DHT dht(PINO_DHT, TIPO_DHT);
SoftwareSerial espSerial(10, 11);

const unsigned long DEBOUNCE_MS=35, DUPLO_MS=450, HOLD_MS=2000, ENVIO_MS=500;

bool sistemaArmado=true, alertaManual=false, emergencia=false, alerta=false, alertaSite=false;
bool movimento=false, portaAberta=false;
float temperatura=0, umidade=0;

bool leituraAnterior=HIGH, estadoBotao=HIGH;
unsigned long tempoDebounce=0, inicioPressao=0, tempoUltimoClique=0;
bool cliquePendente=false, segundoClique=false, holdExecutado=false;
unsigned long ultimoEnvio=0;
String linhaComando="";

// ===== MELODIAS =====
bool feedback=false, chirpArm=false;
unsigned long somInicio=0, somDur=0;

void tocarFeedback(bool armar){ feedback=true; chirpArm=armar; somInicio=millis(); somDur=armar?700:450; }

void definirSistema(bool armar){
  sistemaArmado=armar;
  alertaManual=false; emergencia=false; alerta=false; alertaSite=false;
  cliquePendente=false; segundoClique=false;
  tocarFeedback(armar);
  Serial.println(sistemaArmado?"SISTEMA ARMADO":"SISTEMA DESARMADO");
}
void alternarSistema(){ definirSistema(!sistemaArmado); }

void lerComandosDoSite(){
  while(espSerial.available()){
    char c=espSerial.read();
    if(c=='\n'){
      linhaComando.trim();
      if(linhaComando=="ARMAR"&&!sistemaArmado){Serial.println("SITE: ARMAR");definirSistema(true);}
      else if(linhaComando=="DESARMAR"&&sistemaArmado){Serial.println("SITE: DESARMAR");definirSistema(false);}
      else if(linhaComando=="ALERTA"&&sistemaArmado&&!alertaSite){alertaSite=true;Serial.println("SITE: ALERTA");}
      else if(linhaComando=="ALERTA_OFF"&&alertaSite){alertaSite=false;Serial.println("SITE: ALERTA OFF");}
      linhaComando="";
    } else if(c!='\r'){ if(linhaComando.length()<20) linhaComando+=c; else linhaComando=""; }
  }
}

void acionarAlerta(){ if(!sistemaArmado)return; alertaManual=true; emergencia=false; Serial.println("ALERTA ACIONADO"); }
void acionarEmergencia(){ if(!sistemaArmado)return; emergencia=true; alertaManual=false; Serial.println("EMERGENCIA"); }

void atualizarBotao(){
  unsigned long agora=millis();
  bool leitura=digitalRead(PINO_BOTAO);
  if(leitura!=leituraAnterior){leituraAnterior=leitura;tempoDebounce=agora;}
  if(agora-tempoDebounce<DEBOUNCE_MS)return;
  if(leitura!=estadoBotao){
    estadoBotao=leitura;
    if(estadoBotao==LOW){ inicioPressao=agora;holdExecutado=false;
      segundoClique=cliquePendente&&(agora-tempoUltimoClique<=DUPLO_MS);
      if(segundoClique)cliquePendente=false; }
    else{
      unsigned long d=agora-inicioPressao;
      if(holdExecutado)return;
      if(d>=HOLD_MS){holdExecutado=true;alternarSistema();return;}
      if(!sistemaArmado)return;
      if(segundoClique){segundoClique=false;cliquePendente=false;acionarEmergencia();}
      else{cliquePendente=true;tempoUltimoClique=agora;}
    }
  }
  if(estadoBotao==LOW&&!holdExecutado&&agora-inicioPressao>=HOLD_MS){holdExecutado=true;alternarSistema();}
  if(cliquePendente&&agora-tempoUltimoClique>DUPLO_MS){cliquePendente=false;acionarAlerta();}
}

void atualizarSensores(){
  float t=dht.readTemperature(),u=dht.readHumidity();
  if(!isnan(t))temperatura=t; if(!isnan(u))umidade=u;
  movimento=digitalRead(PINO_PIR)==HIGH;
  portaAberta=digitalRead(PINO_REED)==HIGH;
}

void atualizarAlertas(){
  bool sensores=sistemaArmado&&(movimento||portaAberta);
  alerta=sistemaArmado&&(alertaManual||sensores||emergencia||alertaSite);
}

// ===== SAÍDAS COM MELODIAS =====
void atualizarSaidas(){
  unsigned long agora=millis();
  bool on=false;
  if(feedback){
    unsigned long f=agora-somInicio;
    if(f>=somDur) feedback=false;
    else on = chirpArm ? (f<150||(f>=250&&f<400)||(f>=500&&f<650)) : (f<400);
  }
  else if(alerta){
    if(emergencia)        on=(agora%200)<100;                       // emerg: piscar rápido
    else if(alertaSite){ unsigned long f=agora%1000;                // site: 3 bips + pausa
      on=(f<100)||(f>=200&&f<300)||(f>=400&&f<500); }
    else                  on=true;                                   // normal: contínuo
  }
  digitalWrite(PINO_LED,on);
  digitalWrite(PINO_BUZZER,on);
}

void enviarDados(){
  espSerial.print(temperatura);espSerial.print(",");
  espSerial.print(umidade);espSerial.print(",");
  espSerial.print(movimento);espSerial.print(",");
  espSerial.print(portaAberta);espSerial.print(",");
  espSerial.print(sistemaArmado);espSerial.print(",");
  espSerial.print(alerta);espSerial.print(",");
  espSerial.print(emergencia);espSerial.print(",");
  espSerial.println(alertaSite);
}

void setup(){
  Serial.begin(9600);espSerial.begin(9600);dht.begin();
  pinMode(PINO_LED,OUTPUT);pinMode(PINO_BUZZER,OUTPUT);
  pinMode(PINO_BOTAO,INPUT_PULLUP);pinMode(PINO_REED,INPUT_PULLUP);pinMode(PINO_PIR,INPUT);
  digitalWrite(PINO_LED,LOW);digitalWrite(PINO_BUZZER,LOW);
  Serial.println("TTRACKING INICIADO");
}

void loop(){
  lerComandosDoSite();
  atualizarBotao();
  atualizarSensores();
  atualizarAlertas();
  atualizarSaidas();
  if(millis()-ultimoEnvio>=ENVIO_MS){ultimoEnvio=millis();enviarDados();}
}