# ---------- Stage 1: Build JAR ----------
# Multi-stage build using Maven and JDK 21 to compile the Spring Boot fat JAR
FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /app

# Copy POM first so dependency resolution is cached across source-only edits
COPY pom.xml .
# Pre-fetch dependencies in batch mode for faster/offline-capable builds
RUN mvn dependency:go-offline -B

# Copy application sources and package the executable JAR (skipping tests in container build)
COPY src ./src
RUN mvn clean package -DskipTests -B

# ---------- Stage 2: Lightweight Runtime ----------
# Minimal Alpine JRE 21 image to keep container footprint and cold-start overhead small
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Copy the built fat JAR from the build stage into the runtime image
COPY --from=build /app/target/*.jar app.jar

# Copy Kafka SSL/TLS truststore required by the consumer/producer configuration
COPY kafka-truststore.jks /app/kafka-truststore.jks
# Document the HTTP port exposed by the Spring Boot application
EXPOSE 8080

# Tuned for low-memory environments while avoiding severe GC stalls on /actuator/health:
# - UseContainerSupport & MaxRAMPercentage adapt heap to cgroup limits
# - G1GC with MaxGCPauseMillis caps stop-the-world pauses
# - urandom prevents entropy blocking during TLS/JWT initialization

# Container-aware JVM tuning: keeps heap proportional to cgroup limits, caps metaspace, and avoids GC stalls
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=70.0 -XX:MaxMetaspaceSize=224m -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -Djava.security.egd=file:/dev/./urandom"

# Run as non-root user when supported by image permissions; use sh -c so JAVA_OPTS expands cleanly
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]


# --- Docker CLI reference commands (run from the repo root, not inside Dockerfile) ---
# docker.io/durvesh502/tomato-live-backend


# docker rm -f tomato-live-api
# docker rmi tomato-live-backend
# docker build --no-cache -t durvesh502/tomato-live-backend:latest .
# docker tag tomato-live-backend:latest durvesh502/tomato-live-backend:latest
# docker push durvesh502/tomato-live-backend:latest
# docker run -d -p 8080:8080 --name tomato-live-api durvesh502/tomato-live-backend:latest
# docker logs -f tomato-live-api