FROM eclipse-temurin:17-jdk-jammy
WORKDIR /app
RUN apt-get update && apt-get install -y maven
COPY . .
# Se os arquivos estiverem dentro de uma pasta, entramos nela para rodar o Maven:
RUN cd "ttracking (2)" && mvn clean package -DskipTests
RUN cp "ttracking (2)/target/ttracking-1.0.0.jar" ./ttracking-1.0.0.jar
EXPOSE 8080
CMD ["java", "-jar", "ttracking-1.0.0.jar"]
