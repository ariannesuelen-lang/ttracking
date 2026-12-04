FROM eclipse-temurin:17-jdk-jammy
WORKDIR /app
COPY . .
RUN ./mvnw -B -DskipTests package
EXPOSE 8080
CMD ["java", "-jar", "target/ttracking-1.0.0.jar"]
