/* Configuracao do TTracking — edite antes de publicar o site.

   api: URL do backend Spring Boot.
        - ""  = mesma origem (quando o app e servido pelo proprio backend)
        - ex.: "https://ttracking-backend.onrender.com"
   site: codigo do local padrao ("casa", "escritorio"...).
   token: token da API, somente se TTRACKING_API_TOKEN estiver configurado no backend.

   Se o backend estiver fora do ar, o site cai automaticamente no modo MQTT
   direto (broker.hivemq.com), que funciona sem backend. */
window.TTRACKING_CONFIG = {
  api: "",
  site: "casa",
  token: ""
};
