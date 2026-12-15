FROM maven:3.9.9-eclipse-temurin-17 AS build

WORKDIR /app

COPY pom.xml .
COPY src ./src

RUN mvn -B -DskipTests clean package

FROM eclipse-temurin:17-jre

WORKDIR /app

COPY --from=build /app/target/ticketflow-1.0.0.jar app.jar

EXPOSE 8080

ENV APP_UPLOAD_DIR=/tmp/ticketflow-uploads

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
