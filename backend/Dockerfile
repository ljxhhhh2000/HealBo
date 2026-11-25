FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY backend/docker-maven-settings.xml /root/.m2/settings.xml
COPY backend/pom.xml .
RUN mvn -s /root/.m2/settings.xml -B dependency:go-offline
COPY backend/src ./src
RUN mvn -s /root/.m2/settings.xml -B package -DskipTests

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /workspace/target/healbo-backend-0.1.0.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
