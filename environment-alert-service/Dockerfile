FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/environment-alert-service-*.jar app.jar
COPY config config
ENV THRESHOLDS_PATH=file:/app/config/alert_thresholds.json
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "app.jar"]
