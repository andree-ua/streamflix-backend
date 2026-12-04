# syntax=docker/dockerfile:1

# ============================================================
# Etapa 1 - Build (Maven + JDK 17, imagen Alpine ligera)
# ============================================================
FROM maven:3.9.9-eclipse-temurin-17-alpine AS build

WORKDIR /app

# Cachear dependencias: si pom.xml no cambia, esta capa se reutiliza.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Codigo fuente y build del JAR ejecutable (sin tests: corren en CI/local).
COPY src ./src
RUN mvn -B -q clean package -DskipTests

# ============================================================
# Etapa 2 - Runtime (solo JRE 17, sin Maven ni codigo fuente)
# ============================================================
FROM eclipse-temurin:17-jre-alpine

WORKDIR /app

# Usuario no root por seguridad.
RUN addgroup -S spring && adduser -S spring -G spring

COPY --from=build /app/target/*.jar /app/app.jar
RUN chown -R spring:spring /app

USER spring:spring

# Render inyecta PORT en runtime; el default es solo para local/Docker.
ENV PORT=8080

EXPOSE 8080

# Render Free = 512 MB / 0.1 CPU.
#   - MaxRAMPercentage=60.0 -> la JVM usa como maximo ~300 MB y deja el
#     resto al sistema operativo (evita OOM kills del contenedor).
#   - UseSerialGC -> GC mas eficiente con 1 solo nucleo y poca memoria.
#   - TieredStopAtLevel=1 -> arranque mas rapido (menos JIT en cold start).
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60.0 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Dspring.jmx.enabled=false -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
