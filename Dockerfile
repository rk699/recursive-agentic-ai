FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN apt-get update && apt-get install -y --no-install-recommends maven && rm -rf /var/lib/apt/lists/* \
    && mvn -B -DskipTests clean package

FROM eclipse-temurin:21-jre
RUN groupadd -r agent && useradd -r -g agent agent
WORKDIR /app
RUN mkdir -p /app/data /app/workspace && chown -R agent:agent /app
COPY --from=build /app/target/recursive-agentic-ai-1.0.0.jar /app/app.jar
USER agent
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
