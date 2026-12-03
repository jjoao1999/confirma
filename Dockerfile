# Confirma API (sandbox) — imagem em duas fases
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY core ./core
COPY spring ./spring
RUN mvn -q -B -pl spring -am package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/spring/target/confirma-api-*.jar app.jar
EXPOSE 8081
USER 1000
ENTRYPOINT ["java", "-jar", "app.jar"]
