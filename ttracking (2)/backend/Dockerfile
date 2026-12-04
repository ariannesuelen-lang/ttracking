FROM eclipse-temurin:21-jre
WORKDIR /app

# O jar ja vem pronto no build; se nao, descomente a linha abaixo:
# COPY target/ttracking-1.0.0.jar app.jar
COPY target/ttracking-1.0.0.jar app.jar

ENV PORT=8080 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD wget -qO- http://localhost:8080/api/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
