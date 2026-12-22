FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml .
COPY gateway/pom.xml gateway/
COPY auth/pom.xml auth/
COPY order/pom.xml order/
COPY dispatch/pom.xml dispatch/
COPY payment/pom.xml payment/
COPY tracking/pom.xml tracking/
COPY ai-support/pom.xml ai-support/
COPY tracking/src tracking/src
RUN --mount=type=cache,target=/root/.m2,sharing=locked mvn -B -ntp -pl tracking -am clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
USER appuser
WORKDIR /app
COPY --from=build /workspace/tracking/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
