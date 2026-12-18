ARG JAR_SOURCE=builder
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

COPY pom.xml ./
RUN mvn -B dependency:go-offline

COPY src src
RUN mvn -B package -DskipTests

# CI reuses the exact JAR produced by the Maven job. Local builds default to builder.
FROM scratch AS ci-jar
COPY ci-artifact/*.jar /build/target/

FROM ${JAR_SOURCE} AS packaged

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S sia && adduser -S -G sia sia

COPY --from=packaged /build/target/*.jar app.jar
RUN chown -R sia:sia /app

USER sia

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
  CMD wget -T 4 -qO- http://127.0.0.1:8080/api/health >/dev/null || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70.0", "-Djava.security.egd=file:/dev/./urandom", "-jar", "app.jar"]
