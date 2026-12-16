# Multi-stage Dockerfile for Backend (Spring Boot / Java 21)
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY pom.xml mvnw sonar-project.properties checkstyle.xml README.md ./
COPY .mvn .mvn
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
COPY src ./src
# Build production jar skipping tests for faster image build
RUN ./mvnw clean package -Pprod -DskipTests -ntp

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=builder /app/target/*.jar app.jar
# Swagger (api-docs) stays off in production images
ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080
ENTRYPOINT ["java", "-Djava.security.egd=file:/dev/./urandom", "-jar", "app.jar"]
