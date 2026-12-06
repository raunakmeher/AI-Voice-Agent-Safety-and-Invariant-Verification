FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY backend/vigilant/pom.xml ./pom.xml
COPY backend/vigilant/src ./src
RUN mvn -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21.0.7_6-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /workspace/target/vigilant-0.0.1-SNAPSHOT.jar /app/vigilant.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/vigilant.jar"]
