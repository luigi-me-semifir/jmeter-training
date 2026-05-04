# ─── Stage 1 : Build ───────────────────────────────────────────
FROM maven:3.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

# Copie pom.xml d'abord pour bénéficier du cache Docker
COPY pom.xml .
RUN mvn dependency:go-offline -q

# Copie les sources et build
COPY src ./src
RUN mvn package -DskipTests -q

# ─── Stage 2 : Runtime ─────────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Télécharger l'agent OpenTelemetry Java (traces auto-instrumentées)
# Version 2.3.0 : supporte Spring Boot 3.x, JDBC, HTTP client, etc.
ADD https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.3.0/opentelemetry-javaagent.jar /otel-agent.jar

# Copier le JAR depuis le stage builder
COPY --from=builder /build/target/antipatterns-demo.jar app.jar

# Expose le port applicatif
EXPOSE 8080

# Variables OTel configurées au runtime via docker-compose
ENV OTEL_SERVICE_NAME=antipatterns-demo \
    OTEL_TRACES_EXPORTER=otlp \
    OTEL_METRICS_EXPORTER=none \
    OTEL_LOGS_EXPORTER=none \
    JAVA_OPTS="-Xms256m -Xmx512m"

# Lancement avec l'agent OTel attaché
ENTRYPOINT ["sh", "-c", \
  "java $JAVA_OPTS \
   -javaagent:/otel-agent.jar \
   -jar app.jar"]
