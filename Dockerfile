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
ENV PORT=8080 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

# sh -c permite expandir JAVA_OPTS y respetar ${PORT} via Spring Boot.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
