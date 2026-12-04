/* TTracking — PWA (app de celular + site)
   Falante: API REST + SSE do backend, com fallback direto por MQTT via WebSocket. */

const $ = (id) => document.getElementById(id);

const CONFIG = {
  // URL do backend. Vazio = mesma origem (quando servido pelo proprio backend).
  // Em deploy separado (Netlify), aponte para a URL do backend, ex:
  // api: "https://ttracking-backend.onrender.com"
  api: (window.TTRACKING_CONFIG && window.TTRACKING_CONFIG.api) || "",
  // Codigo do local padrao (casa, escritorio...).
  site: (window.TTRACKING_CONFIG && window.TTRACKING_CONFIG.site) || "casa",
  // Token opcional da API (se o backend exigir).
  token: (window.TTRACKING_CONFIG && window.TTRACKING_CONFIG.token) || "",
  // Broker MQTT publico (usado como fallback quando o backend nao responde).
  mqttUrl: "wss://broker.hivemq.com:8884/mqtt",
  topicPrefix: "ttracking",
};

const state = {
  deviceId: localStorage.getItem("ttSite") || CONFIG.site,
  snapshot: null,
  historico: [],
  eventos: [],
  temp: [],
  umid: [],
  fonte: "api", // "api" | "mqtt"
  mqtt: null,
  es: null,
  ultimoDado: 0,
  pendente: false,
};

function apiBase() {
  return CONFIG.api.replace(/\/$/, "");
}

function apiUrl(path) {
  const base = apiBase();
  return base + path;
}

function authHeaders() {
  const h = { "Content-Type": "application/json" };
  if (CONFIG.token) h["X-TT-Token"] = CONFIG.token;
  return h;
}

/* ------------------------------------------------------------------ */
/* Toast                                                               */
/* ------------------------------------------------------------------ */
let toastTimer;
function toast(msg, tipo = "info") {
  const t = $("toast");
  t.textContent = msg;
  t.className = "toast visivel " + tipo;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (t.className = "toast"), 2800);
}

function setConexao(texto, cls = "") {
  const c = $("conexao");
  c.textContent = texto;
  c.className = "cx " + cls;
}

/* ------------------------------------------------------------------ */
/* Renderizacao                                                         */
/* ------------------------------------------------------------------ */
function aplicar(d) {
  if (!d) return;
  state.snapshot = d;
  state.ultimoDado = Date.now();

  const armado = !!d.armado;
  const alerta = !!d.alerta;
  const alertaSite = !!d.alertaSite;
  const emergencia = !!d.emergencia;

  $("nomeSite").textContent = d.site || state.deviceId;
  $("temp").textContent = Number(d.temperatura ?? 0).toFixed(1);
  $("umi").textContent = Number(d.umidade ?? 0).toFixed(1);
  $("mov").textContent = d.movimento ? "SIM" : "NÃO";
  $("mov").className = "v " + (d.movimento ? "alerta-cor" : "");
  $("por").textContent = d.porta ? "ABERTA" : "FECHADA";
  $("por").className = "v " + (d.porta ? "alerta-cor" : "");

  // Estado geral
  const pill = $("estadoSistema");
  pill.textContent = armado ? "ARMADO" : "DESARMADO";
  pill.className = "estado " + (armado ? "armado" : "desarmado");

  // LED + botao principal
  $("led").className = "led " + (armado ? "on" : "off");
  $("ct").textContent = armado ? "Armado" : "Desarmado";
  const bt = $("bt");
  bt.textContent = armado ? "DESARMAR" : "ARMAR";
  bt.className = "btn " + (armado ? "desarmar" : "armar");
  $("pd").textContent = state.pendente ? "confirmando…" : "";

  // Alerta remoto
  const ba = $("ba");
  ba.textContent = alertaSite ? "CANCELAR ALERTA" : "ACIONAR ALERTA";
  ba.className = "btn " + (alertaSite ? "alerta-off" : "alerta");
  ba.disabled = !armado;
  $("pda").textContent = !armado ? "arme para usar" : "";

  // Alertas
  const al = $("al");
  if (!armado) {
    al.textContent = "Desarmado: alertas desligados.";
    al.className = "msg normal";
  } else if (emergencia) {
    al.textContent = "EMERGÊNCIA!";
    al.className = "msg critico";
  } else if (alertaSite) {
    al.textContent = "ALERTA DO SITE (intermitente)";
    al.className = "msg aviso";
  } else if (alerta) {
    al.textContent = "ALERTA ATIVO";
    al.className = "msg aviso";
  } else {
    al.textContent = "Nenhum alerta.";
    al.className = "msg normal";
  }

  const em = $("em");
  em.textContent = emergencia ? "EMERGÊNCIA ACIONADA!" : "Emergência off.";
  em.className = "msg " + (emergencia ? "critico" : "normal");

  // Historico (grafico)
  state.temp.push(Number(d.temperatura ?? 0));
  state.umid.push(Number(d.umidade ?? 0));
  if (state.temp.length > 120) {
    state.temp.shift();
    state.umid.shift();
  }
  desenhar();

  // Online/offline
  if (d.online === false) {
    setConexao("● Dispositivo offline", "off");
  } else {
    setConexao(
      "● AO VIVO · " + state.deviceId + (state.fonte === "mqtt" ? " (MQTT)" : ""),
      "on"
    );
  }
}

function desenhar() {
  const c = $("graf");
  if (!c) return;
  const x = c.getContext("2d");
  const dpr = window.devicePixelRatio || 1;
  const w = c.clientWidth;
  const h = c.clientHeight;
  if (c.width !== w * dpr || c.height !== h * dpr) {
    c.width = w * dpr;
    c.height = h * dpr;
  }
  x.setTransform(dpr, 0, 0, dpr, 0, 0);
  x.clearRect(0, 0, w, h);

  const min = 0;
  const max = 50;
  const serie = (arr, cor) => {
    if (arr.length < 2) return;
    x.beginPath();
    x.strokeStyle = cor;
    x.lineWidth = 2;
    x.lineJoin = "round";
    arr.forEach((v, i) => {
      const px = (i / (arr.length - 1)) * w;
      const py = h - ((v - min) / (max - min)) * h;
      i ? x.lineTo(px, py) : x.moveTo(px, py);
    });
    x.stroke();
  };
  serie(state.temp, "#38bdf8");
  serie(state.umid, "#22c55e");

  x.fillStyle = "#8fa3bd";
  x.font = "10px sans-serif";
  x.fillText("Temp", 6, 12);
  x.fillStyle = "#22c55e";
  x.fillText("Umid", 46, 12);
}

function mostrarEventos(lista) {
  const ul = $("log");
  ul.innerHTML = lista
    .map((e) => {
      const hora = (e.h || e.occurredAt || "").toString().slice(11, 19);
      const txt = e.t || e.description || "";
      return `<li><b>${hora}</b>${txt}</li>`;
    })
    .join("");
}

/* ------------------------------------------------------------------ */
/* Fonte 1: API do backend (REST + SSE)                                 */
/* ------------------------------------------------------------------ */
async function carregarEstado() {
  const r = await fetch(apiUrl(`/api/sites/${encodeURIComponent(state.deviceId)}/state`), {
    headers: authHeaders(),
    cache: "no-store",
  });
  if (!r.ok) throw new Error("state " + r.status);
  return r.json();
}

async function carregarEventos() {
  const r = await fetch(
    apiUrl(`/api/sites/${encodeURIComponent(state.deviceId)}/events`),
    { headers: authHeaders(), cache: "no-store" }
  );
  if (!r.ok) throw new Error("events " + r.status);
  return r.json();
}

async function carregarHistorico() {
  const r = await fetch(
    apiUrl(`/api/sites/${encodeURIComponent(state.deviceId)}/history`),
    { headers: authHeaders(), cache: "no-store" }
  );
  if (!r.ok) throw new Error("history " + r.status);
  return r.json();
}

async function mandarComando(acao) {
  const r = await fetch(
    apiUrl(`/api/sites/${encodeURIComponent(state.deviceId)}/command`),
    {
      method: "POST",
      headers: authHeaders(),
      body: JSON.stringify({ acao }),
    }
  );
  const j = await r.json();
  if (!r.ok || !j.ok) throw new Error(j.msg || "falha no comando");
  return j;
}

function conectarSSE() {
  if (state.es) state.es.close();
  const url = apiUrl(
    `/api/sites/${encodeURIComponent(state.deviceId)}/stream`
  );
  const es = new EventSource(url);
  state.es = es;

  es.addEventListener("state", (ev) => {
    try {
      aplicar(JSON.parse(ev.data));
    } catch (e) {}
  });

  es.addEventListener("event", (ev) => {
    try {
      const e = JSON.parse(ev.data);
      state.eventos.unshift(e);
      state.eventos = state.eventos.slice(0, 100);
      mostrarEventos(state.eventos);
    } catch (e) {}
  });

  es.onerror = () => {
    setConexao("● Reconectando…", "off");
  };
  es.onopen = () => {
    state.fonte = "api";
    setConexao("● Conectado ao servidor", "on");
  };
}

async function iniciarAPI() {
  const snap = await carregarEstado();
  state.fonte = "api";
  aplicar(snap);
  conectarSSE();

  try {
    mostrarEventos(await carregarEventos());
  } catch (e) {}

  try {
    const hist = await carregarHistorico();
    state.temp = hist
      .slice()
      .reverse()
      .map((h) => Number(h.temperatura ?? 0));
    state.umid = hist
      .slice()
      .reverse()
      .map((h) => Number(h.umidade ?? 0));
    desenhar();
  } catch (e) {}
}

/* ------------------------------------------------------------------ */
/* Fonte 2: fallback direto por MQTT (WebSocket)                       */
/* ------------------------------------------------------------------ */
function topics(site) {
  const p = CONFIG.topicPrefix;
  return {
    d: `${p}/${site}/dados`,
    st: `${p}/${site}/status`,
    e: `${p}/${site}/eventos`,
    c: `${p}/${site}/comando`,
  };
}

function conectarMQTT() {
  if (!window.mqtt) {
    setConexao("● MQTT indisponível (biblioteca não carregou)", "off");
    return;
  }
  if (state.mqtt) {
    try { state.mqtt.end(true); } catch (e) {}
    state.mqtt = null;
  }
  const tp = topics(state.deviceId);
  const client = window.mqtt.connect(CONFIG.mqttUrl, {
    clientId: "tt-web-" + Math.random().toString(16).slice(2, 10),
    reconnectPeriod: 3000,
    clean: true,
    keepalive: 30,
  });
  state.mqtt = client;

  client.on("connect", () => {
    state.fonte = "mqtt";
    setConexao("● Nuvem ok · " + state.deviceId, "on");
    client.subscribe([tp.d, tp.st, tp.e]);
  });
  client.on("offline", () => setConexao("● Sem internet", "off"));
  client.on("close", () => setConexao("● Reconectando…", "off"));
  client.on("message", (t, m) => {
    const s = m.toString();
    if (t === tp.st) {
      setConexao(
        s === "offline" ? "● Dispositivo OFFLINE" : "● Dispositivo online",
        s === "offline" ? "off" : "on"
      );
      return;
    }
    if (t === tp.e) {
      const e = { h: new Date().toISOString(), t: s };
      state.eventos.unshift(e);
      state.eventos = state.eventos.slice(0, 100);
      mostrarEventos(state.eventos);
      return;
    }
    if (t === tp.d) {
      try {
        aplicar(JSON.parse(s));
      } catch (e) {}
    }
  });
}

function comandoMQTT(acao) {
  const tp = topics(state.deviceId);
  const cmd =
    acao === "armar" ? "ARMAR"
    : acao === "desarmar" ? "DESARMAR"
    : acao === "alerta" ? "ALERTA"
    : "ALERTA_OFF";
  if (!state.mqtt) throw new Error("MQTT desconectado");
  state.mqtt.publish(tp.c, cmd);
}

/* ------------------------------------------------------------------ */
/* Comandos (API com fallback MQTT)                                     */
/* ------------------------------------------------------------------ */
async function alternarArme() {
  const b = $("bt");
  b.disabled = true;
  const acao = state.snapshot && state.snapshot.armado ? "desarmar" : "armar";
  try {
    if (state.fonte === "api") {
      state.pendente = true;
      aplicar({ ...state.snapshot, ...{}, pendente: true });
      $("pd").textContent = "confirmando…";
      const j = await mandarComando(acao.toUpperCase());
      state.pendente = false;
      toast(
        j.sent ? (acao === "armar" ? "ARMADO" : "DESARMADO")
               : "Enfileirado (MQTT offline)",
        j.sent ? "ok" : "aviso"
      );
      try { aplicar(await carregarEstado()); } catch (e) {}
    } else {
      comandoMQTT(acao);
      toast(acao === "armar" ? "ARMADO" : "DESARMADO", "ok");
    }
  } catch (e) {
    state.pendente = false;
    // API fora: tenta o caminho MQTT direto.
    try {
      comandoMQTT(acao);
      toast("Enviado via MQTT", "aviso");
    } catch (e2) {
      toast("Falha ao enviar comando", "erro");
    }
  }
  setTimeout(() => (b.disabled = false), 500);
}

async function alternarAlerta() {
  const b = $("ba");
  b.disabled = true;
  const on = !(state.snapshot && state.snapshot.alertaSite);
  const acao = on ? "ALERTA" : "ALERTA_OFF";
  try {
    if (state.fonte === "api") {
      await mandarComando(acao);
      toast(on ? "Alerta ON" : "Alerta off", "ok");
      try { aplicar(await carregarEstado()); } catch (e) {}
    } else {
      comandoMQTT(on ? "alerta" : "alerta_off");
      toast(on ? "Alerta ON" : "Alerta off", "ok");
    }
  } catch (e) {
    try {
      comandoMQTT(on ? "alerta" : "alerta_off");
      toast("Enviado via MQTT", "aviso");
    } catch (e2) {
      toast("Falha ao acionar alerta", "erro");
    }
  }
  setTimeout(() => (b.disabled = false), 500);
}

/* ------------------------------------------------------------------ */
/* Troca de local                                                       */
/* ------------------------------------------------------------------ */
async function trocarSite() {
  const v = $("inpSite").value.trim().toLowerCase();
  if (!v || v === state.deviceId) return;
  state.deviceId = v;
  localStorage.setItem("ttSite", v);
  state.temp = [];
  state.umid = [];
  state.eventos = [];
  if (state.es) { state.es.close(); state.es = null; }
  if (state.mqtt) { try { state.mqtt.end(true); } catch (e) {} state.mqtt = null; }
  setConexao("● Conectando…", "");
  await iniciar();
  toast("Local: " + v);
}

/* ------------------------------------------------------------------ */
/* Boot                                                                */
/* ------------------------------------------------------------------ */
async function iniciar() {
  $("inpSite").value = state.deviceId;
  try {
    await iniciarAPI();
  } catch (e) {
    // Backend indisponivel: segue direto por MQTT (site puro).
    setConexao("● Servidor fora — usando MQTT direto", "off");
    conectarMQTT();
  }
}

window.addEventListener("load", async () => {
  await iniciar();

  // Monitor de dados frescos.
  setInterval(() => {
    if (state.ultimoDado && Date.now() - state.ultimoDado > 12000) {
      setConexao("● Sem dados recentes", "off");
    }
  }, 2000);

  // Refresca eventos/historico pela API a cada 30s.
  setInterval(async () => {
    if (state.fonte !== "api") return;
    try { mostrarEventos(await carregarEventos()); } catch (e) {}
  }, 30000);

  window.addEventListener("resize", desenhar);

  // Atalho vindo do menu de atalhos do PWA.
  const acaoUrl = new URLSearchParams(location.search).get("acao");
  if (acaoUrl === "armar" || acaoUrl === "desarmar") {
    const b = $("bt");
    if (state.snapshot && state.snapshot.armado !== (acaoUrl === "armar")) {
      await alternarArme();
    }
  }

  // Botao de instalar (Android/Chrome).
  const btnInstall = $("btnInstall");
  window.addEventListener("beforeinstallprompt", (e) => {
    e.preventDefault();
    state.installPrompt = e;
    btnInstall.style.display = "inline-block";
  });
  btnInstall.addEventListener("click", async () => {
    if (!state.installPrompt) return;
    state.installPrompt.prompt();
    state.installPrompt = null;
    btnInstall.style.display = "none";
  });
});

$("bt").addEventListener("click", alternarArme);
$("ba").addEventListener("click", alternarAlerta);
$("btnTrocar").addEventListener("click", trocarSite);
$("inpSite").addEventListener("keydown", (e) => {
  if (e.key === "Enter") trocarSite();
});
